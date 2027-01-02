/*
 * Copyright 2026 FlexiAtom
 *
 * SPDX-License-Identifier: Apache-2.0
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
*/

//! Ayagami Android JNI bridge — B 方案：wgpu 离屏渲染 → CPU RGBA → GLES 纹理上传。
//! 渲染通路与 upstream demo / headless probe 一致：set_pose + prepare（内部唯一 drive）。

use std::sync::Mutex;

use ayagami::{
    core::{Item, ItemArray, Model},
    file, meta, physics,
    pose::{self, Pose},
};
use ayagami_render::{ModelRenderer, RenderColorspace, RenderOptions};
use glam::f32::Affine2;
use jni::{
    objects::{JByteArray, JClass, JObject, JString},
    sys::{jboolean, jfloat, jint, jstring},
    JNIEnv,
};
use pollster::FutureExt;
use serde_json::Value;

// ── motion3 求值（Cubism 官方格式）──
// Segments 是扁平数组：先 1 个 point [time, value]，再反复：
//   segment identifier (0=linear, 1=cubic bézier, 2=stepped, 3=inverse-stepped)
//   + 1 个 point（linear/stepped/inverse）或 3 个 point（bezier 的 P1/P2/P3）
// AreBeziersRestricted=true 时 P1.t=P0.t+(P3.t-P0.t)/3、P2.t=2/3 处，
// 所以 x(t) 线性，y 直接按三次 bezier 在 [0,1] 参数上求值。
fn curve_value(segs: &[f32], t: f64) -> f32 {
    if segs.len() < 2 { return 0.0; }
    let mut i = 0usize;
    let mut p0t = segs[0] as f64;
    let mut p0v = segs[1] as f64;
    if t <= p0t { return p0v as f32; }
    i += 2;
    while i < segs.len() {
        let ident = segs[i] as i32;
        i += 1;
        match ident {
            1 => { // cubic bezier: 3 points (P1, P2, P3)
                if i + 6 > segs.len() { break; }
                let p1t = segs[i] as f64; let p1v = segs[i+1] as f64;
                let p2t = segs[i+2] as f64; let p2v = segs[i+3] as f64;
                let p3t = segs[i+4] as f64; let p3v = segs[i+5] as f64;
                i += 6;
                if t <= p3t {
                    let span = p3t - p0t;
                    if span <= 0.0 { return p3v as f32; }
                    let u = ((t - p0t) / span).clamp(0.0, 1.0);
                    // restricted bezier：控制点 t 固定在 1/3、2/3，x(u)=u，y 用 P1/P2/P3 的 value
                    let om = 1.0 - u;
                    let v = om*om*om*p0v + 3.0*om*om*u*p1v + 3.0*om*u*u*p2v + u*u*u*p3v;
                    return v as f32;
                }
                p0t = p3t; p0v = p3v;
            }
            0 => { // linear: 1 point (end)
                if i + 2 > segs.len() { break; }
                let p3t = segs[i] as f64; let p3v = segs[i+1] as f64;
                i += 2;
                if t <= p3t {
                    let span = p3t - p0t;
                    if span <= 0.0 { return p3v as f32; }
                    let u = ((t - p0t) / span).clamp(0.0, 1.0);
                    return (p0v + (p3v - p0v) * u) as f32;
                }
                p0t = p3t; p0v = p3v;
            }
            2 | 3 => { // stepped / inverse-stepped: 1 point (end)
                if i + 2 > segs.len() { break; }
                let p3t = segs[i] as f64; let p3v = segs[i+1] as f64;
                i += 2;
                if t <= p3t {
                    return (if ident == 2 { p0v } else { p3v }) as f32;
                }
                p0t = p3t; p0v = p3v;
            }
            _ => break,
        }
    }
    p0v as f32
}

#[derive(Clone)]
struct Curve {
    id: String,
    segs: Vec<f32>,
}

// ── 表情（exp3.json）──
//
// vendored 的 ayagami 0.2.0 尚未实现表达式文件（上游 README TODO「Expression file support」
// 未勾），这里按 Cubism exp3.json 规格在本桥内实现：
//   { "Type": "Live2D Expression",
//     "FadeInTime": 0.5, "FadeOutTime": 0.5,            // 顶层淡入/淡出；缺省或 <0 用本桥默认
//     "Parameters": [ { "Id": "ParamEyeLOpen", "Value": 0,
//                       "Blend": "Add" | "Multiply" | "Overwrite",
//                       "FadeInTime": -1, "FadeOutTime": -1 } ] }
// 语义：触发后淡入 → 保持 EXPR_HOLD_SECS 秒 → 自动淡出；期间再收到新指令（新表情）会把
// 旧表情从当前权重立刻转入淡出、新表情淡入（「优先执行下一个指令」）。
// 参数级 FadeInTime/FadeOutTime 暂不单独实现（统一用表达式级权重）。

/// 表情从触发到开始淡出的总时长（秒）——用户口径「只执行 3 秒，随后自动淡出」。
const EXPR_HOLD_SECS: f64 = 3.0;
/// exp3 未写 FadeInTime/FadeOutTime 时的默认淡入/淡出时长（秒）。
const EXPR_DEFAULT_FADE_IN: f64 = 0.5;
const EXPR_DEFAULT_FADE_OUT: f64 = 0.5;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum BlendKind {
    Add,
    Multiply,
    Overwrite,
}

impl BlendKind {
    fn parse(s: &str) -> Self {
        match s.trim().to_ascii_lowercase().as_str() {
            "multiply" => BlendKind::Multiply,
            "overwrite" => BlendKind::Overwrite,
            _ => BlendKind::Add, // 缺省/未知一律按 Add（实测模型大多写 Add）
        }
    }
}

#[derive(Clone, Debug)]
struct ExprParam {
    id: String,
    value: f32,
    blend: BlendKind,
}

#[derive(Clone, Debug)]
struct Expression {
    params: Vec<ExprParam>,
    fade_in: f64,
    fade_out: f64,
}

fn parse_expression(v: &Value) -> anyhow::Result<Expression> {
    let fade = |key: &str, default: f64| -> f64 {
        v.get(key)
            .and_then(|x| x.as_f64())
            .filter(|x| *x >= 0.0)
            .unwrap_or(default)
    };
    let fade_in = fade("FadeInTime", EXPR_DEFAULT_FADE_IN);
    let fade_out = fade("FadeOutTime", EXPR_DEFAULT_FADE_OUT);
    let arr = v
        .get("Parameters")
        .and_then(|x| x.as_array())
        .ok_or_else(|| anyhow::anyhow!("exp3: no Parameters"))?;
    let mut params = Vec::with_capacity(arr.len());
    for p in arr {
        let Some(id) = p
            .get("Id")
            .and_then(|x| x.as_str())
            .filter(|s| !s.is_empty())
        else {
            continue;
        };
        let value = p.get("Value").and_then(|x| x.as_f64()).unwrap_or(0.0) as f32;
        let blend = BlendKind::parse(p.get("Blend").and_then(|x| x.as_str()).unwrap_or("Add"));
        params.push(ExprParam {
            id: id.to_string(),
            value,
            blend,
        });
    }
    Ok(Expression {
        params,
        fade_in,
        fade_out,
    })
}

/// 参数混合：先按 Blend 求「表达式目标值」，再按权重从当前值线性过渡。
fn blend_expression_value(current: f32, value: f32, blend: BlendKind, weight: f32) -> f32 {
    let target = match blend {
        BlendKind::Add => current + value,
        BlendKind::Multiply => current * value,
        BlendKind::Overwrite => value,
    };
    current + (target - current) * weight
}

/// 缓动正弦（与 motion fade 同口径）：x∈[0,1] → 0→1 平滑过渡。
fn ease_sine(x: f64) -> f32 {
    let x = x.clamp(0.0, 1.0);
    ((1.0 - (std::f64::consts::PI * x).cos()) * 0.5) as f32
}

/// 淡入进度（dur<=0 时视为立即完成，避免除零）。
fn ramp(elapsed: f64, dur: f64) -> f32 {
    if dur <= 0.0 {
        1.0
    } else {
        ease_sine(elapsed / dur)
    }
}

/// 一次正在执行的表情。权重是「到当前时刻」的纯函数（不做逐帧累加），
/// 掉帧/暂停后恢复不会跑偏；两条 GL 线程并发进 renderFrame 由 INSTANCE 互斥串行。
struct ActiveExpr {
    expr: Expression,
    started: std::time::Instant,
    /// 被新指令顶掉后转入淡出的时刻；None = 仍在淡入/保持期（满 3 秒自然淡出）
    release_at: Option<std::time::Instant>,
    /// 转入淡出那一刻的权重（淡出从它降到 0；被顶掉时可能 < 1）
    release_from: f32,
}

impl ActiveExpr {
    fn weight_at(&self, now: std::time::Instant) -> f32 {
        if let Some(at) = self.release_at {
            let out_t = now.duration_since(at).as_secs_f64();
            if out_t >= self.expr.fade_out {
                return 0.0;
            }
            return self.release_from * (1.0 - ease_sine(out_t / self.expr.fade_out));
        }
        let elapsed = now.duration_since(self.started).as_secs_f64();
        if elapsed <= EXPR_HOLD_SECS {
            ramp(elapsed, self.expr.fade_in)
        } else {
            let out_t = elapsed - EXPR_HOLD_SECS;
            if out_t >= self.expr.fade_out {
                0.0
            } else {
                1.0 - ease_sine(out_t / self.expr.fade_out)
            }
        }
    }

    fn finished(&self, now: std::time::Instant) -> bool {
        match self.release_at {
            Some(at) => now.duration_since(at).as_secs_f64() >= self.expr.fade_out,
            None => {
                let elapsed = now.duration_since(self.started).as_secs_f64();
                elapsed >= EXPR_HOLD_SECS + self.expr.fade_out
            }
        }
    }
}

/// 把正在执行的表情层按触发顺序叠进 pose（后触发的混合在后 = 优先）。
/// 模型不存在的参数跳过；结果按参数描述符的 min/max 夹紧。
fn apply_expressions(pose: &mut Pose, actives: &mut Vec<ActiveExpr>, now: std::time::Instant) {
    actives.retain(|a| !a.finished(now));
    for a in actives.iter() {
        let w = a.weight_at(now);
        if w <= 0.0 {
            continue;
        }
        for p in &a.expr.params {
            let key = pose::Key::param(p.id.as_str());
            let Some((_, desc)) = pose.map().get(&key) else {
                continue;
            };
            let (min, max, default) = (desc.min, desc.max, desc.default);
            let cur = pose.get_flattened(&key).unwrap_or(default);
            let v = blend_expression_value(cur, p.value, p.blend, w).clamp(min, max);
            pose.set(&key, v);
        }
    }
}

/// 让所有仍在淡入/保持期的表情转入淡出（新指令顶掉旧指令用）。
fn release_active_expressions(actives: &mut Vec<ActiveExpr>, now: std::time::Instant) {
    for a in actives.iter_mut() {
        if a.release_at.is_none() {
            let w = a.weight_at(now);
            a.release_at = Some(now);
            a.release_from = w;
        }
    }
    actives.retain(|a| !a.finished(now));
}

struct Instance {
    device: wgpu::Device,
    queue: wgpu::Queue,
    renderer: ModelRenderer<file::ParsedModel, std::sync::Arc<file::ParsedModel>>,
    model: std::sync::Arc<file::ParsedModel>,
    curves: Vec<Curve>,
    duration: f64,
    overrides: Vec<(String, f32)>,
    /** SDK 同款 fadeWeight 混合：每条参数的 sourceValue 逐帧递推（CubismMotion.java:557）。 */
    param_source: std::collections::HashMap<String, f32>,
    motion_start: std::time::Instant,
    /// 物理引擎（physics3.json）。None = 模型没带物理、或 loadPhysics 未调用/失败，
    /// 此时衣服头发完全不摆（旧版本一直如此：物理从来没接过线）。
    physics: Option<physics::PhysicsEngine>,
    /// 上一帧时刻，供物理按真实 dt 积分。
    last_frame: std::time::Instant,
    /// 模型真实拥有的参数名。setParam 用它区分「参数存在」与「模型压根没这个参数」——
    /// 旧实现无条件返回 1，于是 Kotlin 侧"参数被拒"的诊断日志永远不会打出来。
    param_keys: std::collections::HashSet<String>,
    /**
     * 内容视图 (u0,v0,u1,v1)：loadModel 探针实测的模型内容 bbox（IDENTITY 渲染下的
     * clip 坐标）外扩 8% 边距。每帧 transform 把这块映满离屏纹理——旧版 IDENTITY
     * 让内容只占纹理 ~35% 像素（实测 41.8%宽×84%高），白付 65% 帧成本还被线性
     * 放大导致模糊。None = 探针无内容，退回 IDENTITY 全 `[-1,1]²`。
     */
    view: Option<(f32, f32, f32, f32)>,
    /**
     * 帧渲染持久状态（perf: frame-pipeline）：持久离屏纹理 + staging（同步回读）。
     * 尺寸变化或换模型时重建（None）；详见 [FramePipe]。
     */
    pipe: Option<FramePipe>,
    /// 已加载的表情定义（name → 表达式）。换模型（loadModel）时清空。
    expressions: std::collections::HashMap<String, Expression>,
    /// 正在执行/淡出的表情层（按触发顺序；见 [apply_expressions]）。
    active_exprs: Vec<ActiveExpr>,
}

/// 帧渲染持久状态（perf: frame-pipeline）。
///
/// 旧路径每帧新建离屏纹理、staging buffer、两个 command encoder，渲染后再经
/// to_vec→逐行拷贝→byte_array_from_slice 三次完整拷贝 + 一个新 10.6MB ByteArray
/// ——60fps 下 ~640MB/s 分配造成持续 GC 压力。现在：
/// - 离屏纹理与 staging buffer 常驻（尺寸变化才重建）；
/// - 渲染与纹理拷贝合并为一次 submit；
/// - 像素直写调用方常驻的 Java 输出数组（不经中间 Vec）。
///
/// 为什么回读仍是同步的：本分支第一版试过「双缓冲 + map_async 异步流水线」
/// （本帧渲染与上一帧回读重叠），真机回撤——1664² 的拷贝+回读经常赶不上一个
/// 帧周期，「收割上一帧」的模式长期输出 2~3 帧前的旧像素，宠物一顿一顿跳帧、
/// 偶尔定格（双窗口同开时 GPU 负载翻倍更糟）。同步回读保证每帧都是新像素；
/// 持久资源 + 直写 Java 数组已把旧路径的每帧大头消掉，比基线仍快一截。
struct FramePipe {
    w: u32,
    h: u32,
    /// 行跨距：wgpu 的 copy_texture_to_buffer 要求 bytes_per_row 为 256 的倍数
    ///（1664×4=6656 恰为 26×256，常规尺寸走无填充快路）。
    bpr: u32,
    /// 持久离屏纹理（创建一次，逐帧复用）。
    tex: ayagami_render::texture::Texture,
    /// staging：COPY_DST（收纹理拷贝）+ MAP_READ（同步回读映射）。
    stage: wgpu::Buffer,
}

impl FramePipe {
    fn new(device: &wgpu::Device, w: u32, h: u32) -> Self {
        let bpr = (w * 4).next_multiple_of(256);
        let tex = ayagami_render::texture::Texture::new(
            device,
            glam::UVec2::new(w, h),
            wgpu::TextureFormat::Rgba8Unorm,
            Some(1),
            Some("ayagami-frame"),
        );
        let stage = device.create_buffer(&wgpu::BufferDescriptor {
            label: Some("ayagami-staging"),
            size: bpr as u64 * h as u64,
            usage: wgpu::BufferUsages::COPY_DST | wgpu::BufferUsages::MAP_READ,
            mapped_at_creation: false,
        });
        Self {
            w,
            h,
            bpr,
            tex,
            stage,
        }
    }
}

static INSTANCE: Mutex<Option<Instance>> = Mutex::new(None);

#[cfg(test)]
mod tests {
    use super::*;

    /// 探针换算：IDENTITY 512² 下内容像素 bbox → 模型坐标 m。
    /// 物理顶行 → my 小（v0），底行 → my 大（v1）。
    #[test]
    fn bbox_to_clip_matches_identity_anchor() {
        let (u0, v0, u1, v1) = bbox_to_clip((0, 511, 0, 511), 512, 512);
        assert!((u0 + 1.0).abs() < 1e-6 && (u1 - 1.0).abs() < 1e-6);
        assert!((v0 + 1.0).abs() < 1e-6 && (v1 - 1.0).abs() < 1e-6);
        // 内置模型实测锚：x=[149,362] y=[36,465]
        let (u0, v0, u1, v1) = bbox_to_clip((149, 362, 36, 465), 512, 512);
        assert!((u0 - -0.4179).abs() < 0.01, "u0={u0}");
        assert!((v0 - -0.8594).abs() < 0.01, "v0={v0}"); // 物理顶行 36 → my 小
        assert!((v1 - 0.8203).abs() < 0.01, "v1={v1}"); // 物理底行 465 → my 大
        assert!(v0 < v1);
    }

    /// 等比 contain：内容铺满离屏的**长边**、短边留透明，且形状不变（两轴同尺度）、
    /// 中心对齐 NDC 原点。内置模型内容 aspect≈0.5 → 高方向贴满 [-1,1]，宽约 ±0.5。
    #[test]
    fn fit_transform_contains_view_isotropically() {
        let view = (-0.4179f32, -0.8594, 0.4179, 0.8203); // 内置模型实测
        let t = fit_transform(view);
        // 复合：p = t * flip * m；flip(x,y)=(x,-y)
        let map = |m: glam::Vec2| t.transform_point2(glam::vec2(m.x, -m.y));
        let c0 = map(glam::vec2(view.0, view.1)); // 顶沿左（u0,v0）
        let c1 = map(glam::vec2(view.2, view.1)); // 顶沿右（u1,v0）
        let c2 = map(glam::vec2(view.0, view.3)); // 底沿左（u0,v1）
        let c3 = map(glam::vec2(view.2, view.3)); // 底沿右（u1,v1）
        // 等比：x 跨度 / y 跨度 == view 宽 / view 高（无变形）
        let span_x = (c1.x - c0.x).abs();
        let span_y = (c0.y - c2.y).abs();
        let aspect = span_x / span_y;
        let view_aspect = (view.2 - view.0) / (view.3 - view.1);
        assert!((aspect - view_aspect).abs() < 1e-4, "aspect={aspect} view={view_aspect}");
        // 长边（y）贴满 [-1,1]
        assert!((span_y - 2.0).abs() < 1e-4, "span_y={span_y}");
        // 中心对齐原点
        assert!(c0.x + c3.x < 1e-4 && c0.y + c3.y < 1e-4);
        // 退化：全 view → T=IDENTITY，m=(0.3,0.7) 经复合 flip → (0.3,-0.7)
        let t = fit_transform((-1.0, -1.0, 1.0, 1.0));
        let p = t.transform_point2(glam::vec2(0.3, -0.7));
        assert!((p.x - 0.3).abs() < 1e-6 && (p.y + 0.7).abs() < 1e-6, "identity退化=({},{})", p.x, p.y);
    }

    /// alpha_bbox 空/满帧。
    #[test]
    fn alpha_bbox_empty_and_full() {
        let w = 4u32; let h = 4u32;
        let px = vec![0u8; (w * h * 4) as usize];
        assert!(alpha_bbox(&px, w, h).is_none());
        let mut px = vec![0u8; (w * h * 4) as usize];
        px[(1 * 4 + 2) * 4 + 3] = 255; // (x=2,y=1)
        assert_eq!(alpha_bbox(&px, w, h), Some((2, 2, 1, 1)));
    }

    /// exp3 解析 + 三种 Blend 的数学。
    #[test]
    fn exp3_parse_and_blend_modes() {
        let v: Value = serde_json::from_str(
            r#"{"Type":"Live2D Expression","Parameters":[
                {"Id":"ParamEyeLOpen","Value":0,"Blend":"Multiply"},
                {"Id":"ParamAngleX","Value":10,"Blend":"Add"},
                {"Id":"ParamMouthForm","Value":1,"Blend":"Overwrite"},
                {"Id":"","Value":1,"Blend":"Add"}
            ]}"#,
        )
        .unwrap();
        let e = parse_expression(&v).unwrap();
        assert_eq!(e.params.len(), 3, "空 Id 应被跳过");
        assert_eq!(e.params[0].blend, BlendKind::Multiply);
        assert_eq!(e.params[1].blend, BlendKind::Add);
        assert_eq!(e.params[2].blend, BlendKind::Overwrite);
        // 缺省 Fade 走默认
        assert_eq!(e.fade_in, EXPR_DEFAULT_FADE_IN);
        assert_eq!(e.fade_out, EXPR_DEFAULT_FADE_OUT);
        // Blend 数学：满权重
        assert_eq!(blend_expression_value(1.0, 0.0, BlendKind::Multiply, 1.0), 0.0);
        assert_eq!(blend_expression_value(0.5, 0.5, BlendKind::Add, 1.0), 1.0);
        assert_eq!(blend_expression_value(0.2, 0.8, BlendKind::Overwrite, 1.0), 0.8);
        // 半权重 = 当前值与目标值的中点
        assert!((blend_expression_value(0.2, 0.8, BlendKind::Overwrite, 0.5) - 0.5).abs() < 1e-6);
        // 零权重 = 不动
        assert_eq!(blend_expression_value(0.3, 0.9, BlendKind::Add, 0.0), 0.3);
    }

    /// 权重包络：淡入 → 保持 3s → 淡出；被顶掉时从当前权重立刻淡出。
    #[test]
    fn expression_envelope_hold_then_fade_and_preempt() {
        let expr = Expression { params: vec![], fade_in: 0.5, fade_out: 0.5 };
        let start = std::time::Instant::now();
        let mk = |release_at: Option<std::time::Instant>, release_from: f32| ActiveExpr {
            expr: expr.clone(),
            started: start,
            release_at,
            release_from,
        };
        let a = mk(None, 0.0);
        let ms = |n: u64| start + std::time::Duration::from_millis(n);
        assert_eq!(a.weight_at(ms(0)), 0.0);
        assert!((a.weight_at(ms(250)) - 0.5).abs() < 1e-3, "淡入半程权重应为 0.5");
        assert_eq!(a.weight_at(ms(1000)), 1.0, "淡入完成满权重");
        assert_eq!(a.weight_at(ms(3000)), 1.0, "3 秒内保持满权重");
        assert!((a.weight_at(ms(3250)) - 0.5).abs() < 1e-3, "淡出半程权重 0.5");
        assert_eq!(a.weight_at(ms(3500)), 0.0, "淡出结束归零");
        assert!(!a.finished(ms(3499)));
        assert!(a.finished(ms(3500)));
        // 预占：从当前权重 0.4 淡出，0.25s 后剩一半 0.2
        let at = ms(1000);
        let b = mk(Some(at), 0.4);
        assert!((b.weight_at(at + std::time::Duration::from_millis(250)) - 0.2).abs() < 1e-3);
        assert!(!b.finished(at + std::time::Duration::from_millis(499)));
        assert!(b.finished(at + std::time::Duration::from_millis(500)));
        // fade_in/fade_out 为 0 不得除零 NaN
        let z = Expression { params: vec![], fade_in: 0.0, fade_out: 0.0 };
        let c = ActiveExpr {
            expr: z,
            started: start,
            release_at: None,
            release_from: 0.0,
        };
        assert_eq!(c.weight_at(ms(1)), 1.0);
        assert_eq!(c.weight_at(ms(3001)), 0.0);
    }
}

fn with_err(env: &JNIEnv<'_>, msg: &str) -> jstring {
    env.new_string(format!("FAIL: {}", msg))
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn ok_string(env: &JNIEnv<'_>, msg: String) -> jstring {
    env.new_string(format!("OK: {}", msg))
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

/// 冒烟测试：创建 wgpu headless device 并报告 adapter/backend。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_smokeTest(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jstring {
    let result = (|| -> anyhow::Result<String> {
        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: wgpu::Backends::PRIMARY,
            flags: Default::default(),
            memory_budget_thresholds: Default::default(),
            backend_options: Default::default(),
            display: None,
        });
        let adapters = instance.enumerate_adapters(wgpu::Backends::all()).block_on();
        let a = adapters.into_iter().next().ok_or_else(|| anyhow::anyhow!("no adapter"))?;
        let info = a.get_info();
        let (_dev, _q) = a.request_device(&wgpu::DeviceDescriptor::default()).block_on()?;
        Ok(format!("adapter={} backend={:?}", info.name, info.backend))
    })();
    match result {
        Ok(s) => ok_string(&env, s),
        Err(e) => with_err(&env, &e.to_string()),
    }
}

/// 离屏渲染核心：set_pose 已完成后，按 transform 渲染 w×h 离屏 → straight-alpha RGBA。
/// renderFrame 与 loadModel 探针共用这一份（探针用 IDENTITY 实测内容 bbox）。
fn render_rgba(
    device: &wgpu::Device,
    queue: &wgpu::Queue,
    renderer: &mut ModelRenderer<file::ParsedModel, std::sync::Arc<file::ParsedModel>>,
    transform: Affine2,
    w: u32,
    h: u32,
) -> anyhow::Result<Vec<u8>> {
    let mut enc = device.create_command_encoder(&wgpu::CommandEncoderDescriptor::default());
    let opts = RenderOptions {
        transform,
        mask_dimensions: glam::UVec2::new(w, h),
        colorspace: RenderColorspace::SRgb,
    };
    renderer.prepare(&mut enc, &opts);
    let tex = ayagami_render::texture::Texture::new(
        device,
        glam::UVec2::new(w, h),
        wgpu::TextureFormat::Rgba8Unorm,
        Some(1),
        Some("ayagami-offscreen"),
    );
    {
        let mut pass = enc.begin_render_pass(&wgpu::RenderPassDescriptor {
            label: None,
            color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                view: &tex.view,
                resolve_target: None,
                ops: wgpu::Operations {
                    load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                    store: wgpu::StoreOp::Store,
                },
                depth_slice: None,
            })],
            depth_stencil_attachment: None,
            timestamp_writes: None,
            occlusion_query_set: None,
            multiview_mask: None,
        });
        renderer.render(&mut pass, wgpu::TextureFormat::Rgba8Unorm);
    }
    queue.submit([enc.finish()]);
    let (tx, rx) = std::sync::mpsc::channel();
    tex.download(device, queue, move |buf, bpr| {
        tx.send((buf.to_vec(), bpr)).ok();
    });
    device.poll(wgpu::PollType::wait_indefinitely())?;
    let (pixels, bpr) = rx.recv().map_err(|_| anyhow::anyhow!("download failed"))?;
    // premultiplied 直通：wgpu 输出即 premultiplied，不再解包成 straight。
    // 理由（2026-12-10 画质主因排查，evidence/live2d-display-quality-fix）：
    // straight 数据在 GL_LINEAR 放大（离屏 1024 → 上屏 quad ~1654）时，
    // 边缘 rgb 与 a 独立插值，再走 SRC_ALPHA 会把 alpha 平方 → 半透明边暗晕。
    // premultiplied 数据插值 + ONE/ONE_MINUS_SRC_ALPHA 才是正确的 coverage 混合
    // （vendor 直绘用的 PREMULTIPLIED_ALPHA_BLENDING 同口径）。
    // 这里只处理 bpr 行对齐，不逐像素动通道。
    let mut out = vec![0u8; (w * h * 4) as usize];
    for y in 0..h as usize {
        let src = y * bpr as usize;
        let len = w as usize * 4;
        out[y * len..(y + 1) * len].copy_from_slice(&pixels[src..src + len]);
    }
    Ok(out)
}

/// RGBA 帧里 alpha>0 的包围盒（行 0 = 物理顶）。空内容返回 None。
fn alpha_bbox(pixels: &[u8], w: u32, h: u32) -> Option<(u32, u32, u32, u32)> {
    let (mut x0, mut x1) = (w, 0u32);
    let (mut y0, mut y1) = (h, 0u32);
    for y in 0..h as usize {
        let row = y * w as usize * 4;
        for x in 0..w as usize {
            if pixels[row + x * 4 + 3] != 0 {
                let (x, y) = (x as u32, y as u32);
                if x < x0 { x0 = x; } if x > x1 { x1 = x; }
                if y < y0 { y0 = y; } if y > y1 { y1 = y; }
            }
        }
    }
    if x1 < x0 || y1 < y0 { None } else { Some((x0, x1, y0, y1)) }
}

/// 像素 bbox → 模型坐标 m=(mx,my) 的包围盒 (u0,v0,u1,v1)，前提探针 transform=IDENTITY。
/// prepare 内部把相机设为 `transform * scale(1,-1)`，即 IDENTITY 时 NDC=(mx,-my)。
/// 纹理 row0（物理顶）↔ NDC y=+1 ↔ my 最小侧；故物理顶行 → v0（小）、物理底行 → v1（大）。
/// 所以这里 v 轴是「向下为正」，与纹理行序一致；x 不变。
fn bbox_to_clip(bb: (u32, u32, u32, u32), w: u32, h: u32) -> (f32, f32, f32, f32) {
    let (x0, x1, y0, y1) = bb;
    let u0 = 2.0 * x0 as f32 / w as f32 - 1.0;
    let u1 = 2.0 * (x1 + 1) as f32 / w as f32 - 1.0;
    let v0 = 2.0 * y0 as f32 / h as f32 - 1.0; // 物理顶行 → my 小
    let v1 = 2.0 * (y1 + 1) as f32 / h as f32 - 1.0; // 物理底行 → my 大
    (u0, v0, u1, v1)
}

/// 内容视图 → 离屏 transform（**等比 contain**，不变形）。
/// 离屏是正方形；把内容 bbox 等比放大到长边贴满 NDC、短边留透明，形状不变：
/// s = min(2/Δu, 2/Δv)，view 中心移到 NDC 原点。
/// 对比旧 IDENTITY：内容只占 41.8%宽×84%高（65% 帧成本白付），等比 contain 后
/// 内容高贴满离屏、有效像素 ×(768/430)²≈3.2 倍 → 修复模糊。
/// 复合相机 T = transform * flip（flip=(x,-y)）：flip 后 y∈[-v1,-v0]，
/// 故 tx = -s·(u0+u1)/2，ty = +s·(v0+v1)/2。
/// view=全 [-1,1]² 时退化为 IDENTITY（与旧帧恒等）。
fn fit_transform(view: (f32, f32, f32, f32)) -> Affine2 {
    let (u0, v0, u1, v1) = view;
    let s = (2.0 / (u1 - u0)).min(2.0 / (v1 - v0));
    let tx = -s * (u0 + u1) * 0.5;
    let ty = s * (v0 + v1) * 0.5;
    Affine2::from_scale_angle_translation(glam::vec2(s, s), 0.0, glam::vec2(tx, ty))
}

/// 加载模型：moc3 字节 + 贴图字节数组（PNG/JPEG）。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_loadModel(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    moc: JByteArray<'_>,
    textures: JObject<'_>,
) -> jstring {
    let result = (|| -> anyhow::Result<String> {
        // 性能成分分解（pet-form-load-latency §2）：各段 uptime 计时，拼进返回串由 Java 侧打出。
        // 只读观测，不改加载逻辑。
        let t_enter = std::time::Instant::now();
        let moc_bytes = env.convert_byte_array(moc)?;
        let arr = jni::objects::JObjectArray::from(textures);
        let len = env.get_array_length(&arr)?;
        let mut tex_bytes = Vec::with_capacity(len as usize);
        for i in 0..len {
            let elem: JByteArray<'_> = env.get_object_array_element(&arr, i)?.into();
            tex_bytes.push(env.convert_byte_array(elem)?);
        }
        let t_jni_copy = std::time::Instant::now();
        let tex_refs: Vec<&[u8]> = tex_bytes.iter().map(|v| &v[..]).collect();

        let instance = wgpu::Instance::new(wgpu::InstanceDescriptor {
            backends: wgpu::Backends::PRIMARY,
            flags: Default::default(),
            memory_budget_thresholds: Default::default(),
            backend_options: Default::default(),
            display: None,
        });
        let adapters = instance.enumerate_adapters(wgpu::Backends::all()).block_on();
        let adapter = adapters
            .into_iter()
            .next()
            .ok_or_else(|| anyhow::anyhow!("no adapter"))?;
        let (device, queue) = adapter.request_device(&wgpu::DeviceDescriptor::default()).block_on()?;
        let t_device = std::time::Instant::now();

        let mut rdr = std::io::BufReader::new(std::io::Cursor::new(moc_bytes));
        let model = std::sync::Arc::new(file::ParsedModel::load(&mut rdr)?);
        let mut renderer = ModelRenderer::new(device.clone(), queue.clone())?;
        renderer.load_model(model.clone(), &tex_refs)?;
        let t_load = std::time::Instant::now();
        let canvas = model.canvas_properties().dimensions;

        // 收集参数名表：setParam 要靠它回答"这个参数存在吗"
        let probe_pose = Pose::new(&*model);
        let param_keys: std::collections::HashSet<String> = probe_pose
            .map()
            .iter()
            .filter_map(|(k, _)| match k {
                pose::Key::Param(name) => Some(name.to_string()),
                pose::Key::Part(_) => None,
            })
            .collect();

        // 探针：IDENTITY 渲一帧 512²，alpha bbox → clip 内容区域（外扩 8%）。
        // 旧版每帧 IDENTITY，内容只占纹理 ~35% 像素（实测 41.8%宽×84%高）：
        // 白付 65% 帧成本，上屏还要被线性放大 → 模糊。探针给满幅 transform 定基准。
        const PROBE: u32 = 512;
        let probe_rgba = render_rgba(&device, &queue, &mut renderer, Affine2::IDENTITY, PROBE, PROBE)?;
        let content = alpha_bbox(&probe_rgba, PROBE, PROBE)
            .map(|bb| bbox_to_clip(bb, PROBE, PROBE));
        let view = content.map(|(u0, v0, u1, v1)| {
            let pad = 0.08f32;
            let cu = (u0 + u1) * 0.5;
            let cv = (v0 + v1) * 0.5;
            let hu = (u1 - u0) * 0.5 * (1.0 + pad);
            let hv = (v1 - v0) * 0.5 * (1.0 + pad);
            (cu - hu, cv - hv, cu + hu, cv + hv)
        });
        let t_probe = std::time::Instant::now();
        let ms = |a: std::time::Instant, b: std::time::Instant| b.duration_since(a).as_millis();

        let info = format!(
            "artmeshes={} textures={} canvasW={} canvasH={} params={} view={} jnicopy_ms={} wgpu_ms={} decode_ms={} probe_ms={}",
            model.artmeshes().count(),
            tex_bytes.len(),
            canvas.x,
            canvas.y,
            param_keys.len(),
            view.map_or("none".to_string(), |(u0, v0, u1, v1)|
                format!("[{:.4},{:.4},{:.4},{:.4}]", u0, v0, u1, v1)),
            ms(t_enter, t_jni_copy),
            ms(t_jni_copy, t_device),
            ms(t_device, t_load),
            ms(t_load, t_probe),
        );
        *INSTANCE.lock().unwrap() = Some(Instance {
            device,
            queue,
            renderer,
            model,
            curves: Vec::new(),
            duration: 0.0,
            overrides: Vec::new(),
            param_source: std::collections::HashMap::new(),
            motion_start: std::time::Instant::now(),
            physics: None,
            last_frame: std::time::Instant::now(),
            param_keys,
            view,
            pipe: None,
            expressions: std::collections::HashMap::new(),
            active_exprs: Vec::new(),
        });
        Ok(info)
    })();
    match result {
        Ok(s) => ok_string(&env, s),
        Err(e) => with_err(&env, &e.to_string()),
    }
}

/// 加载 motion3 JSON 的曲线（Id + Segments），供 renderFrame 求值。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_loadMotion(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    json: JString<'_>,
) -> jstring {
    let result = (|| -> anyhow::Result<String> {
        let json_str: String = env.get_string(&json)?.into();
        let v: Value = serde_json::from_str(&json_str)?;
        let curves = v["Curves"]
            .as_array()
            .ok_or_else(|| anyhow::anyhow!("no Curves"))?
            .iter()
            .map(|c| Curve {
                id: c["Id"].as_str().unwrap_or("").to_string(),
                segs: c["Segments"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .map(|x| x.as_f64().unwrap() as f32)
                    .collect(),
            })
            .collect::<Vec<_>>();
        let mut guard = INSTANCE.lock().unwrap();
        let inst = guard.as_mut().ok_or_else(|| anyhow::anyhow!("no model loaded"))?;
        let duration = v["Meta"]["Duration"].as_f64().unwrap_or(0.0);
        inst.curves = curves;
        inst.duration = duration;
        inst.motion_start = std::time::Instant::now();
        inst.param_source.clear();
        Ok(format!("curves={} duration={}", inst.curves.len(), duration))
    })();
    match result {
        Ok(s) => ok_string(&env, s),
        Err(e) => with_err(&env, &e.to_string()),
    }
}

/// 加载 physics3.json（衣服/头发摆动的唯一来源）。
///
/// ayagami 自带物理引擎（`physics::PhysicsEngine`），只要把 physics3 配置喂进去并每帧
/// `update` 即可——**不需要改 vendored 的 ayagami 本体**，本函数只做配置反序列化与生命周期管理。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_loadPhysics(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    json: JString<'_>,
) -> jstring {
    let result = (|| -> anyhow::Result<String> {
        let json_str: String = env.get_string(&json)?.into();
        let config: meta::Physics3 = serde_json::from_str(&json_str)?;
        let settings = config.physics_settings.len();
        // compatible(None) = 用配置里声明的 Fps（缺省 60），与原实现口径一致
        let engine = physics::PhysicsEngine::new(config, physics::PhysicsOptions::compatible(None));
        let mut guard = INSTANCE.lock().unwrap();
        let inst = guard.as_mut().ok_or_else(|| anyhow::anyhow!("no model loaded"))?;
        inst.physics = Some(engine);
        inst.last_frame = std::time::Instant::now();
        Ok(format!("settings={}", settings))
    })();
    match result {
        Ok(s) => ok_string(&env, s),
        Err(e) => with_err(&env, &e.to_string()),
    }
}

/// 外部参数覆盖（点击/拖拽用），在 motion 曲线之上相加覆盖。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_setParam(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    id: JString<'_>,
    value: jfloat,
) -> jboolean {
    let id_str: String = match env.get_string(&id) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    let mut guard = INSTANCE.lock().unwrap();
    if let Some(inst) = guard.as_mut() {
        // 参数不存在就明确回 0：旧实现一律回 1，Kotlin 侧那条"参数被拒"诊断日志于是永远是死的
        if !inst.param_keys.is_empty() && !inst.param_keys.contains(&id_str) {
            return 0;
        }
        if let Some(existing) = inst.overrides.iter_mut().find(|(k, _)| k == &id_str) {
            existing.1 = value;
        } else {
            inst.overrides.push((id_str, value));
        }
        1
    } else {
        0
    }
}

/// 加载一条表情定义（exp3.json 文本）。name = 界面与提示词里用的表情名（一般来自文件名或 model3 声明）。
/// 解析失败不连坐模型：返回 FAIL 串由 Kotlin 侧跳过该条并记日志。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_loadExpression(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    name: JString<'_>,
    json: JString<'_>,
) -> jstring {
    let result = (|| -> anyhow::Result<String> {
        let name_str: String = env.get_string(&name)?.into();
        let json_str: String = env.get_string(&json)?.into();
        let v: Value = serde_json::from_str(&json_str)?;
        let expr = parse_expression(&v)?;
        let n = expr.params.len();
        let mut guard = INSTANCE.lock().unwrap();
        let inst = guard.as_mut().ok_or_else(|| anyhow::anyhow!("no model loaded"))?;
        inst.expressions.insert(name_str, expr);
        Ok(format!("OK: params={}", n))
    })();
    match result {
        Ok(s) => ok_string(&env, s),
        Err(e) => with_err(&env, &e.to_string()),
    }
}

/// 清空全部表情定义与正在执行的表情层（换形象后重新扫描前调用；loadModel 自身也会清）。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_clearExpressions(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) {
    if let Some(inst) = INSTANCE.lock().unwrap().as_mut() {
        inst.expressions.clear();
        inst.active_exprs.clear();
    }
}

/// 触发表情：淡入 → 保持 3 秒 → 自动淡出；期间再次触发会先把当前表情转入淡出、再淡入新表情
/// （「优先执行下一个指令」）。未知表情名返回 false，当前正在执行的表情不受影响。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_setExpression(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    name: JString<'_>,
) -> jboolean {
    let name_str: String = match env.get_string(&name) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };
    let mut guard = INSTANCE.lock().unwrap();
    let Some(inst) = guard.as_mut() else {
        return 0;
    };
    let Some(expr) = inst.expressions.get(&name_str).cloned() else {
        return 0;
    };
    let now = std::time::Instant::now();
    let active = &mut inst.active_exprs;
    release_active_expressions(active, now);
    active.push(ActiveExpr {
        expr,
        started: now,
        release_at: None,
        release_from: 0.0,
    });
    1
}

/// 渲染一帧：按 timeSec 求值 motion 曲线 → pose → 离屏渲染（持久资源、同步回读）。
///
/// perf: frame-pipeline + buffer-reuse——像素直写调用方常驻的 `out` 数组；
/// 离屏纹理与 staging 常驻、渲染+拷贝合并一次 submit，JNI 侧无每帧分配。
/// 成功必返回 true 且 [out] 为最新一帧像素；失败抛异常并返回 false。
#[no_mangle]
pub extern "C" fn Java_com_meapet_mobile_live2d_AyagamiBridge_renderFrame(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    time_sec: jfloat,
    width: jint,
    height: jint,
    out: JByteArray<'_>,
) -> jboolean {
    let result = (|| -> anyhow::Result<()> {
        let mut guard = INSTANCE.lock().unwrap();
        let inst = guard.as_mut().ok_or_else(|| anyhow::anyhow!("no model loaded"))?;
        let mut pose = Pose::new(&*inst.model);
        // 循环取模。motion3 首尾值本身连续（ParamAngleY t=0 与 t=dur 同为 0），
        // 取模即可平滑循环。之前用错误 bezier 求值导致段边界跳变（抽搐），
        // 并按错误结论加了首尾 fade——求值器修正后 fade 多余且会引入停顿，已移除。
        let dur = inst.duration;
        let t = if dur > 0.0 { (time_sec as f64) % dur } else { time_sec as f64 };
        // 对齐官方 SDK（CubismMotion.java:460-465,557）：fadeWeight = easingSine(t/1s)，
        // v = sourceValue + (value - sourceValue) * fadeWeight，sourceValue 逐帧递推。
        // motion 启动后 1 秒内从模型默认姿态柔和淡入，而非瞬间顶格。
        let elapsed = inst.motion_start.elapsed().as_secs_f64();
        const FADE_IN: f64 = 1.0;
        let fade_weight = if elapsed >= FADE_IN { 1.0 } else {
            let x = (elapsed / FADE_IN).clamp(0.0, 1.0);
            (1.0 - (std::f64::consts::PI * x).cos()) * 0.5 // easing sine
        } as f32;
        for c in &inst.curves {
            let target = curve_value(&c.segs, t);
            let key = pose::Key::param(c.id.as_str());
            let default = pose.map().get(&key).map(|(_, d)| d.default).unwrap_or(0.0);
            let source = *inst.param_source.entry(c.id.clone()).or_insert(default);
            let v = source + (target - source) * fade_weight;
            inst.param_source.insert(c.id.clone(), v);
            pose.set(&key, v);
        }
        for (k, v) in &inst.overrides {
            pose.set(&pose::Key::param(k.as_str()), *v);
        }
        // 表情层：在 overrides 之后、物理之前——3 秒内表情压过兜底眨眼与拖拽视线，
        // 物理输出仍按 Cubism 惯例最后覆盖；呼吸参数（ParamBreath）表情一般不动，照常跑。
        apply_expressions(&mut pose, &mut inst.active_exprs, std::time::Instant::now());

        // ── 物理 ──
        // 语义对齐 CubismPhysics：在 motion 与 override **之后**求值，输出覆盖同名参数。
        // 顺序必须是这个——作者常把物理结果烘进 motion 曲线（内置模型的 idle 就在动
        // Param18/33/37 这些物理输出参数），真物理接管后才不会与烘死的曲线打架。
        // dt 取真实帧间隔并钳在 1/240..1/15：掉帧时不让摆幅一步跳飞。
        let dt = {
            let now = std::time::Instant::now();
            let dt = (now - inst.last_frame).as_secs_f32().clamp(1.0 / 240.0, 1.0 / 15.0);
            inst.last_frame = now;
            dt
        };
        if let Some(engine) = inst.physics.as_mut() {
            engine.update(&mut pose, dt);
        }
        // 关键：set_pose + 不手动 drive —— prepare 内部唯一的 drive 标记 updated，
        // 避「双重 drive 清 updated → 帧间像素零差异」坑。
        inst.renderer.driver().set_pose(&pose);

        let w = width.max(1) as u32;
        let h = height.max(1) as u32;
        // 满幅 transform：把探针实测的内容视图映满离屏（见 Instance.view）。
        // 探针缺失（异常）退回 IDENTITY 全 [-1,1]²，与旧行为一致。
        let transform = inst.view.map_or(Affine2::IDENTITY, fit_transform);

        // ── 持久化出帧（perf: frame-pipeline）──
        // 惰性创建；尺寸变化（换形象等）时重建。
        if inst
            .pipe
            .as_ref()
            .map_or(true, |p| p.w != w || p.h != h)
        {
            inst.pipe = Some(FramePipe::new(&inst.device, w, h));
        }
        let pipe = inst
            .pipe
            .as_mut()
            .ok_or_else(|| anyhow::anyhow!("frame pipe missing"))?;

        // 渲染本帧到持久纹理 + 拷贝进 staging（同一 encoder、一次 submit）。
        {
            let mut enc = inst
                .device
                .create_command_encoder(&wgpu::CommandEncoderDescriptor {
                    label: Some("ayagami-frame"),
                });
            let opts = RenderOptions {
                transform,
                mask_dimensions: glam::UVec2::new(w, h),
                colorspace: RenderColorspace::SRgb,
            };
            inst.renderer.prepare(&mut enc, &opts);
            {
                let mut pass = enc.begin_render_pass(&wgpu::RenderPassDescriptor {
                    label: None,
                    color_attachments: &[Some(wgpu::RenderPassColorAttachment {
                        view: &pipe.tex.view,
                        resolve_target: None,
                        ops: wgpu::Operations {
                            load: wgpu::LoadOp::Clear(wgpu::Color::TRANSPARENT),
                            store: wgpu::StoreOp::Store,
                        },
                        depth_slice: None,
                    })],
                    depth_stencil_attachment: None,
                    timestamp_writes: None,
                    occlusion_query_set: None,
                    multiview_mask: None,
                });
                inst.renderer.render(&mut pass, wgpu::TextureFormat::Rgba8Unorm);
            }
            enc.copy_texture_to_buffer(
                wgpu::TexelCopyTextureInfo {
                    aspect: wgpu::TextureAspect::All,
                    texture: &pipe.tex.texture,
                    mip_level: 0,
                    origin: wgpu::Origin3d::ZERO,
                },
                wgpu::TexelCopyBufferInfo {
                    buffer: &pipe.stage,
                    layout: wgpu::TexelCopyBufferLayout {
                        offset: 0,
                        bytes_per_row: Some(pipe.bpr),
                        rows_per_image: None,
                    },
                },
                wgpu::Extent3d {
                    width: pipe.w,
                    height: pipe.h,
                    depth_or_array_layers: 1,
                },
            );
            inst.queue.submit(Some(enc.finish()));
        }

        // 同步回读：map_async + 等完成（与旧 DownloadBuffer::read_buffer +
        // wait_indefinitely 同一套已证模式）。直写 Java 输出数组后 unmap。
        let (tx, rx) = std::sync::mpsc::channel::<bool>();
        pipe.stage.slice(..).map_async(wgpu::MapMode::Read, move |res| {
            let _ = tx.send(res.is_ok());
        });
        inst.device.poll(wgpu::PollType::wait_indefinitely())?;
        if !rx.recv().unwrap_or(false) {
            anyhow::bail!("frame readback failed");
        }
        let view = pipe.stage.get_mapped_range(0..pipe.bpr as u64 * pipe.h as u64);
        let r = write_rows_to_java(&mut env, &view, pipe, &out);
        drop(view);
        pipe.stage.unmap();
        r?;
        Ok(())
    })();
    match result {
        Ok(()) => 1,
        Err(e) => {
            let _ = env.throw_new("java/lang/RuntimeException", e.to_string());
            0
        }
    }
}

/// 把一帧像素直写 Java 输出数组（不经中间 Vec；perf: buffer-reuse）。
///
/// bpr == w*4 时（如 1664×4=6656 恰为 256 的倍数）数据连续，一次 JNI 写入；
/// 否则逐行写入、跳过行尾填充。jbyte 是 i8，故做指针转视。
fn write_rows_to_java(
    env: &mut JNIEnv<'_>,
    view: &wgpu::BufferView,
    pipe: &FramePipe,
    out: &JByteArray<'_>,
) -> anyhow::Result<()> {
    let src: &[u8] = &view[..];
    let w4 = (pipe.w * 4) as usize;
    let bpr = pipe.bpr as usize;
    let rows = pipe.h as usize;
    let total = w4 * rows;
    debug_assert!(src.len() >= total);
    if bpr == w4 {
        let bytes: &[jni::sys::jbyte] = unsafe {
            std::slice::from_raw_parts(src.as_ptr() as *const jni::sys::jbyte, total)
        };
        env.set_byte_array_region(out, 0, bytes)?;
    } else {
        for y in 0..rows {
            let s = y * bpr;
            let bytes: &[jni::sys::jbyte] = unsafe {
                std::slice::from_raw_parts(src.as_ptr().add(s) as *const jni::sys::jbyte, w4)
            };
            env.set_byte_array_region(out, (y * w4) as jni::sys::jsize, bytes)?;
        }
    }
    Ok(())
}
