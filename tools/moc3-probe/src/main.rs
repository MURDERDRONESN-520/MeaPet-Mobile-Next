// 我方补的探针（非 vendored 原有内容）。
//
// 用途: 以 ayagami 的建模为权威口径，回答「某个参数（例如水印开关 Param91）
// 实际控制哪些 ArtMesh、以什么量控制」，并把驱动前后的可见性/透明度差异打印出来。
//
// 用法: cargo run --release -p ayagami --bin washmark-report -- <moc3> [ParamId...]

use ayagami::core::{
    ArtMesh, ArtMeshForm, BlendFormMap, BlendParamMap, Deformer, DrawGroup, Glue, Item, ItemArray,
    Model, Param, ParamMap, Part,
};
use ayagami::driver::Driver;
use ayagami::file::ParsedModel;
use std::collections::HashMap;
use std::{env, fs::File};

/// param_map uid -> (param id, 该参数内的第几个 map, keypoints)
type Owner = (String, usize, Vec<f32>);

fn bbox(vs: &[ayagami::core::Coord]) -> (f32, f32, f32, f32) {
    let mut x0 = f32::MAX;
    let mut y0 = f32::MAX;
    let mut x1 = f32::MIN;
    let mut y1 = f32::MIN;
    for v in vs {
        x0 = x0.min(v.x);
        y0 = y0.min(v.y);
        x1 = x1.max(v.x);
        y1 = y1.max(v.y);
    }
    (x0, y0, x1, y1)
}

fn main() {
    let args: Vec<String> = env::args().collect();
    let path = args.get(1).expect("usage: washmark-report <moc3> [ParamId...]").clone();
    let focus: Vec<String> = args.iter().skip(2).cloned().collect();

    let mut rdr = File::open(&path).expect("open moc3");
    let model = ParsedModel::load(&mut rdr).expect("load moc3");

    let canvas = model.canvas_properties();
    println!(
        "MODEL\t{}\tcanvas_scale={}\tcanvas_dim={}\tx{}\troot_draw_group={:?}",
        path,
        canvas.scale,
        canvas.dimensions.x,
        canvas.dimensions.y,
        model.root_draw_group().map(|g| g.uid())
    );
    println!(
        "COUNTS\tparams={}\tartmeshes={}\tparts={}\tdeformers={}\tparam_maps={}\tblend_param_maps={}\tglues={}",
        model.params().count(),
        model.artmeshes().count(),
        model.parts().count(),
        model.deformers().count(),
        model.param_maps().count(),
        model.blend_param_maps().count(),
        model.glues().count()
    );

    // ---- 参数侧: 每个参数有几个 map、keypoints 是什么、是否 blendshape
    let mut map_owner: HashMap<u32, Owner> = HashMap::new();
    for p in model.params() {
        let mut nmaps = 0;
        for (i, m) in p.param_maps().into_iter().enumerate() {
            map_owner.insert(m.uid(), (p.id().to_string(), i, m.keypoints().to_vec()));
            nmaps += 1;
        }
        let bmaps: Vec<(u32, Vec<f32>, u32)> = p
            .blend_param_maps()
            .into_iter()
            .map(|m| (m.uid(), m.keypoints().to_vec(), m.neutral_index()))
            .collect();
        println!(
            "PARAM\t{}\tmin={}\tmax={}\tdefault={}\tmaps={}\tblend_maps={:?}",
            p.id(),
            p.min(),
            p.max(),
            p.default(),
            nmaps,
            bmaps
        );
    }

    // ---- 网格侧: 每个网格挂在哪些 param_map 上
    let mut am_by_map: HashMap<u32, Vec<u32>> = HashMap::new();
    let mut am_ids: HashMap<u32, String> = HashMap::new();
    for am in model.artmeshes() {
        let uid = am.uid();
        am_ids.insert(uid, am.id().to_string());
        let mut desc: Vec<String> = Vec::new();
        for m in am.param_maps().into_iter() {
            am_by_map.entry(m.uid()).or_default().push(uid);
            let kp = m.keypoints();
            desc.push(format!(
                "{}:{}",
                m.uid(),
                kp.iter().map(|x| format!("{}", x)).collect::<Vec<_>>().join(",")
            ));
        }
        let blends: Vec<String> = am
            .blend_form_maps()
            .into_iter()
            .flatten()
            .map(|b| {
                let pm = b.param_map();
                format!(
                    "bmap{}:neutral={}:kp={}:forms={}",
                    pm.uid(),
                    pm.neutral_index(),
                    pm.keypoints()
                        .iter()
                        .map(|x| format!("{}", x))
                        .collect::<Vec<_>>()
                        .join(","),
                    b.forms().count()
                )
            })
            .collect();
        println!(
            "AM\t{}\t{}\tvis={}\tverts={}\tidx={:?}\ttex={}\tpart={}\tdef={}\tforms={}\tmaps=[{}]\tblend=[{}]",
            uid,
            am.id(),
            am.visible(),
            am.vertex_count(),
            am.index_range(),
            am.texture(),
            am.part().map(|p| p.id().to_string()).unwrap_or_default(),
            am.deformer().map(|d| d.id().to_string()).unwrap_or_default(),
            am.forms().count(),
            desc.join(" "),
            blends.join(" ")
        );
    }

    // ---- 重点参数: 哪些网格挂在它的 map 上
    for fid in &focus {
        let mut hits: Vec<(u32, String)> = Vec::new();
        for p in model.params() {
            if p.id() != fid.as_str() {
                continue;
            }
            for m in p.param_maps().into_iter() {
                if let Some(list) = am_by_map.get(&m.uid()) {
                    for uid in list {
                        hits.push((*uid, am_ids.get(uid).cloned().unwrap_or_default()));
                    }
                }
            }
        }
        hits.sort();
        println!(
            "FOCUS\t{}\t挂在该参数 param_map 上的网格数={}\t{}",
            fid,
            hits.len(),
            hits.iter()
                .map(|(u, i)| format!("{}#{}", u, i))
                .collect::<Vec<_>>()
                .join(" ")
        );
    }

    // ---- 权威交叉表: 每个 ParamMap 属于哪个参数、keypoints 是什么
    let mut uids: Vec<u32> = map_owner.keys().cloned().collect();
    uids.sort();
    for u in uids {
        let (pid, k, kp) = &map_owner[&u];
        println!(
            "MAP\t{}\t{}\t#{}\tkp=[{}]",
            u,
            pid,
            k,
            kp.iter().map(|x| format!("{}", x)).collect::<Vec<_>>().join(",")
        );
    }
    // 每个网格的 param_map 归属（ParamMapRef 用序号表达: ayagami 未给它们 Item/uid）
    for am in model.artmeshes() {
        let pms = am.param_map_set_view();
        let refs: Vec<String> = pms
            .refs_views()
            .into_iter()
            .enumerate()
            .map(|(k, r)| {
                let mu = r.map_view().uid();
                let (pid, _, _) = map_owner
                    .get(&mu)
                    .cloned()
                    .unwrap_or_else(|| ("<无归属>".to_string(), 0, Vec::new()));
                format!("ref{}->map{}({})", k, mu, pid)
            })
            .collect();
        println!(
            "OWNERS\t{}\t{}\tnrefs={}\t[{}]",
            am.uid(),
            am.id(),
            pms.refs_views().into_iter().count(),
            refs.join(" ")
        );
    }

    // ---- 引用关系: 网格被谁引用（form / glue / clip / draw item）
    for am in model.artmeshes() {
        let clips: Vec<String> = am
            .clips()
            .into_iter()
            .map(|c| format!("{}#{}", c.uid(), c.id()))
            .collect();
        if !clips.is_empty() {
            println!("CLIP\t{}\t{}\tclips=[{}]", am.uid(), am.id(), clips.join(" "));
        }
    }
    for g in model.glues() {
        println!(
            "GLUE\t{}\t{}\t{}#{} <-> {}#{}\tforms={}",
            g.uid(),
            g.id(),
            g.artmesh_1().uid(),
            g.artmesh_1().id(),
            g.artmesh_2().uid(),
            g.artmesh_2().id(),
            g.forms().count()
        );
    }
    if let Some(dg) = model.root_draw_group() {
        let mut n = 0;
        for it in dg.items().into_iter() {
            match it {
                ayagami::core::DrawItem::ArtMesh(am) => {
                    println!("DRAW\t{}\tArtMesh\t{}#{}", n, am.uid(), am.id());
                    n += 1;
                }
                ayagami::core::DrawItem::Part(pi) => {
                    println!("DRAW\t{}\tPart\t{}#{}", n, pi.part.uid(), pi.part.id());
                    n += 1;
                }
            }
        }
    }

    // ---- 重点网格的 form 值（opacity / depth）
    let mut focus_meshes: Vec<u32> = Vec::new();
    for p in model.params() {
        if !focus.iter().any(|f| f.as_str() == p.id()) {
            continue;
        }
        for m in p.param_maps().into_iter() {
            if let Some(list) = am_by_map.get(&m.uid()) {
                focus_meshes.extend(list);
            }
        }
    }
    focus_meshes.sort();
    focus_meshes.dedup();
    for uid in &focus_meshes {
        let am = model.artmeshes().index(*uid as usize).unwrap();
        let fs: Vec<String> = am
            .forms()
            .into_iter()
            .map(|f| format!("op={} depth={}", f.opacity(), f.depth()))
            .collect();
        println!("FORMS\t{}\t{}\t[{}]", uid, am.id(), fs.join(" | "));
    }

    // ---- 驱动模拟: 逐个取值，看每个网格的 visible / opacity 实际变化
    let mut driver = Driver::new(&model);
    // INIT: 不显式 setParam，只看 Driver::new 写入的 default 值驱动出来的初始态
    driver.drive(&model);
    for uid in &focus_meshes {
        let am = model.artmeshes().index(*uid as usize).unwrap();
        if let Some(st) = driver.artmesh_state(*uid) {
            println!(
                "INIT\t{}\t{}\tvis={}\topacity={:.6}\tdepth={}",
                uid,
                am.id(),
                st.visual.visible,
                st.visual.opacity,
                st.depth
            );
        }
    }
    let mut prev: HashMap<u32, (bool, f32, i32)> = HashMap::new();
    for fid in &focus {
        for value in [0.0f32, 0.5f32, 1.0f32] {
            let r = driver.set_param_by_id(fid, value);
            if let Err(e) = r {
                println!("SETERR\t{}\t{}", fid, e);
                continue;
            }
            driver.drive(&model);
            let mut cur: HashMap<u32, (bool, f32, i32)> = HashMap::new();
            for am in model.artmeshes() {
                let uid = am.uid();
                if let Some(st) = driver.artmesh_state(uid) {
                    cur.insert(uid, (st.visual.visible, st.visual.opacity, st.depth));
                    if focus_meshes.contains(&uid) {
                        let (x0, y0, x1, y1) = bbox(st.vertices);
                        let uv = model.texcoord_buffer().unwrap();
                        let off = am.texcoord_offset() as usize;
                        let (u0, v0, u1, v1) = bbox(&uv[off..off + am.vertex_count() as usize]);
                        println!(
                            "DRIVEN\t{}\t{}\tval={}\tvis={}\topacity={:.6}\tdepth={}\tverts={}\tbbox={:.3},{:.3},{:.3},{:.3}\tuv={:.4},{:.4},{:.4},{:.4}",
                            uid,
                            am.id(),
                            value,
                            st.visual.visible,
                            st.visual.opacity,
                            st.depth,
                            st.vertices.len(),
                            x0,
                            y0,
                            x1,
                            y1,
                            u0,
                            v0,
                            u1,
                            v1
                        );
                    }
                }
            }
            if value == 1.0 && !prev.is_empty() {
                let mut diffs: Vec<String> = Vec::new();
                for (uid, a) in &cur {
                    if let Some(b) = prev.get(uid) {
                        if a != b {
                            diffs.push(format!(
                                "{}#{}: vis{}->{}, op{:.4}->{:.4}",
                                uid,
                                am_ids.get(uid).cloned().unwrap_or_default(),
                                b.0,
                                a.0,
                                b.1,
                                a.1
                            ));
                        }
                    }
                }
                println!("DIFF0->1\tcount={}\t{}", diffs.len(), diffs.join(" | "));
            }
            prev = cur;
        }
    }
}
