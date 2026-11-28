"""SB_Player rebuild (#462) - "Traveler's jacket" outfit (user-chosen 2026-11-27).

Run inside Blender after sbp_build:  g = {}; exec(open(PATH).read(), g); g['build_outfit']()

Every piece is a SHELL of the body: the body's own faces in a region (picked by skin weights), smoothed,
pushed off the skin by a guaranteed gap, cut on clean planes and shaped. So each piece keeps the body's
quad topology AND its skin weights (same vertex groups -> same deformation), and is a separate mesh that
#459's equipment slots can swap. Pieces: undershirt, jacket (open front, stand collar, sleeves pushed to
the elbow), trousers, boots, fingerless gloves, bracers, belt, scarf (+ two tails on spring-bone chains),
satchel on a cross-body strap, hair volume (hair slot placeholder).
"""
import bpy, bmesh, math
from mathutils import Vector as V, Matrix
from mathutils.bvhtree import BVHTree

COLL = "NEW_Outfit"
RIG = "SB_Player_Rig"
BODY = "SB_Body"

COLORS = {
    "skin": (0.78, 0.56, 0.44), "linen": (0.86, 0.82, 0.72), "jacket": (0.26, 0.14, 0.07),
    "trousers": (0.24, 0.26, 0.30), "boots": (0.12, 0.075, 0.045), "leather": (0.50, 0.33, 0.20),
    "belt": (0.18, 0.12, 0.08), "scarf": (0.55, 0.12, 0.10), "satchel": (0.62, 0.46, 0.30),
    "metal": (0.70, 0.66, 0.55), "hair": (0.20, 0.13, 0.08),
    "sole": (0.07, 0.045, 0.03), "iron": (0.30, 0.29, 0.28),
}


def coll():
    c = bpy.data.collections.get(COLL) or bpy.data.collections.new(COLL)
    if c.name not in bpy.context.scene.collection.children:
        bpy.context.scene.collection.children.link(c)
    return c


def mat(name):
    m = bpy.data.materials.get("SBP_" + name)
    if m is None:
        m = bpy.data.materials.new("SBP_" + name)
        m.use_nodes = True
    col = COLORS[name] + (1.0,)
    m.diffuse_color = col
    bsdf = next((n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
    if bsdf:
        bsdf.inputs["Base Color"].default_value = col
        bsdf.inputs["Roughness"].default_value = 0.35 if name in ("metal", "iron") else 0.8
        if name == "iron":
            bsdf.inputs["Metallic"].default_value = 0.85
    return m


def drop(name):
    o = bpy.data.objects.get(name)
    if o:
        bpy.data.objects.remove(o, do_unlink=True)


def _sm(a, b, x):
    t = min(1.0, max(0.0, (x - a) / (b - a)))
    return t * t * (3 - 2 * t)


def _family(group):
    for pre in ("shoulder", "upper_arm", "lower_arm", "hand", "thumb", "index", "middle", "ring", "little"):
        if group.startswith(pre):
            return "arm_l" if group.endswith("_l") else "arm_r"
    return "rest"


class Ctx:
    """Body facts shared by every piece."""

    def __init__(self):
        self.body = bpy.data.objects[BODY]
        self.rig = bpy.data.objects[RIG]
        me = self.body.data
        self.names = {g.index: g.name for g in self.body.vertex_groups}
        self.dom = []                       # dominant group per vertex
        self.w = []                         # {group: weight} per vertex
        for v in me.vertices:
            d = {self.names[g.group]: g.weight for g in v.groups
                 if g.weight > 0.001 and not self.names[g.group].startswith("covered")}
            self.w.append(d)
            self.dom.append(max(d, key=d.get) if d else "")
        bm = bmesh.new()
        bm.from_mesh(me)
        self.bvh = BVHTree.FromBMesh(bm)
        bm.free()
        # weight-transfer families: a sleeve must follow its arm, the jacket side the torso
        self.fam = [_family(d) for d in self.dom]
        self.fam_bvh = {}
        for fam in ("arm_l", "arm_r", "rest"):
            verts = [v.co.copy() for v in me.vertices]
            polys = [list(p.vertices) for p in me.polygons
                     if sum(self.fam[i] == fam for i in p.vertices) * 2 > len(p.vertices)]
            self.fam_bvh[fam] = (BVHTree.FromPolygons(verts, polys), polys)
        B = self.rig.data.bones
        self.j = {b.name: (b.head_local.copy(), b.tail_local.copy()) for b in B}
        # garment sources: the body itself (hands, scalp) or the CLOTH PROXY = the closed body retopologized
        # into even quads (cloth topology instead of the body's muscle-following flow)
        self.src = {"body": (me, self.w, self.fam)}
        px = cloth_proxy(self)
        pw, pf = [], []
        for v in px.data.vertices:
            p, _, fi, _ = self.bvh.find_nearest(v.co)
            corners = me.polygons[fi].vertices
            ws = [1.0 / max((me.vertices[c].co - p).length, 1e-5) for c in corners]
            tot = sum(ws)
            acc = {}
            for c, wc in zip(corners, ws):
                for g, w in self.w[c].items():
                    acc[g] = acc.get(g, 0.0) + w * wc / tot
            pw.append(acc)
            pf.append(_family(max(acc, key=acc.get)) if acc else "rest")
        self.src["cloth"] = (px.data, pw, pf)
        self.cur_w = self.w

    def head(self, b):
        return self.j[b][0]

    def tail(self, b):
        return self.j[b][1]

    def dir(self, b):
        h, t = self.j[b]
        return (t - h).normalized()


def wsum(ctx, i, prefixes):
    """weight sum of a SOURCE vertex (the garment being built sets ctx.cur_w to its source's weights)."""
    return sum(w for g, w in ctx.cur_w[i].items() if any(g.startswith(p) for p in prefixes))


def cloth_proxy(ctx, faces=8500):
    """the body retopologized by QuadriFlow into even quads (cached in SBP_ClothProxy, hidden). Rebuilt when
    the body changes (keyed on a cheap fingerprint of its vertex positions)."""
    me = ctx.body.data
    key = f"{len(me.vertices)}:{sum(v.co.x * (i % 7 + 1) + v.co.z for i, v in enumerate(me.vertices)):.5f}:{faces}"
    o = bpy.data.objects.get("SBP_ClothProxy")
    if o and o.get("sbp_key") == key:
        return o
    drop("SBP_ClothProxy")
    m = me.copy()
    m.name = "SBP_ClothProxy"
    o = bpy.data.objects.new("SBP_ClothProxy", m)
    coll().objects.link(o)
    for g in list(o.vertex_groups):
        o.vertex_groups.remove(g)
    ctx_ = dict(object=o, active_object=o, selected_objects=[o], selected_editable_objects=[o])
    with bpy.context.temp_override(**ctx_):
        r = bpy.ops.object.quadriflow_remesh(target_faces=faces, use_mesh_symmetry=True, smooth_normals=True,
                                             seed=3)
    if 'FINISHED' not in r:
        raise RuntimeError("QuadriFlow failed on the cloth proxy")
    o["sbp_key"] = key
    o.hide_set(True)
    o.hide_render = True
    return o


def shell(ctx, name, vpred, gap, smooth=3, cuts=(), color="linen", solid=None, shape=None, keep_min=None,
          extra_smooth=None, protect=None, source="cloth", post=None):
    """vpred(i, co) -> bool picks SOURCE vertices (the cloth proxy, or the body for hands / scalp); faces
    whose verts are all picked are kept. Weights come from transfer_weights at the end."""
    drop(name)
    src_me, sw, sfam = ctx.src[source]
    ctx.cur_w = sw
    me = src_me.copy()
    me.name = name
    for a in [a.name for a in me.attributes if a.name == "orig"]:
        me.attributes.remove(me.attributes[a])
    o = bpy.data.objects.new(name, me)
    coll().objects.link(o)
    o["sbp_source"] = source
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.verts.ensure_lookup_table()
    orig = bm.verts.layers.int.new("orig")
    for v in bm.verts:
        v[orig] = v.index + 1                 # 0 = no origin (verts made later, e.g. the collar rows)
    pick = [vpred(i, v.co) for i, v in enumerate(bm.verts)]
    kill = [f for f in bm.faces if not all(pick[v.index] for v in f.verts)]
    bmesh.ops.delete(bm, geom=kill, context='FACES')
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context='VERTS')
    # relax the anatomy away, then guarantee the gap over the skin
    free = lambda v: not v.is_boundary and not (protect and protect(v.co))   # protected: follows the body
    # smoothing never averages across families (arm <-> torso): in the A-pose the inner arm and the torso
    # side are neighbours across the armpit, and mixing them slid sleeve vertices onto the torso (a web
    # that hung as a flap under the raised arm)
    fam = {v: sfam[v[orig] - 1] for v in bm.verts}

    def fam_smooth(verts, iters):
        for _ in range(iters):
            new = {}
            for v in verts:
                nb = [e.other_vert(v) for e in v.link_edges]
                nb = [o for o in nb if fam[o] == fam[v]]
                if nb:
                    avg = sum((o.co for o in nb), V()) / len(nb)
                    new[v] = v.co + (avg - v.co) * 0.5
            for v, c in new.items():
                v.co = c
    fam_smooth([v for v in bm.verts if free(v)], smooth)
    if extra_smooth:                       # (predicate, iterations): e.g. a boot's toe box
        epred, n = extra_smooth
        fam_smooth([v for v in bm.verts if free(v) and epred(v.co)], n)
    bm.normal_update()
    for v in bm.verts:
        # snap against the body surface of the vertex's own family: a sleeve vertex near the armpit
        # must never be projected onto the torso across the gap
        p, n, _, _ = ctx.fam_bvh[fam[v]][0].find_nearest(v.co)
        if p is None:
            continue
        g = gap(v.co) if callable(gap) else gap
        s = (v.co - p).dot(n)
        if s < g:
            tang = (v.co - p) - n * s
            v.co = p + tang + n * g
    # global safety: the family snap can leave a vertex inside the torso (near the armpit a torso-side
    # vertex may count as arm family). Inside the closed body (ray parity) or nearer than 0.6 x gap to it
    # -> out along the nearest surface normal.
    probe = V((0.31, 0.43, 0.85)).normalized()
    for v in bm.verts:
        g = gap(v.co) if callable(gap) else gap
        hits, o_, n_ = 0, v.co.copy(), 0
        while n_ < 12:
            h, _, _, _ = ctx.bvh.ray_cast(o_, probe, 3.0)
            if h is None:
                break
            hits += 1
            o_ = h + probe * 1e-5
            n_ += 1
        p, n, _, _ = ctx.bvh.find_nearest(v.co)
        if p is None:
            continue
        s_ = (v.co - p).dot(n)
        if hits % 2 == 1 or s_ < 0.6 * g:
            v.co = p + n * g
    pre = set(bm.verts)                   # verts made by the cuts below get no origin (their int layer would
    for co, no, keep_pos, reg in cuts:    # be an AVERAGE of two indices = a random body vertex)
        co, no = V(co), V(no).normalized()
        reg = reg or (lambda c: True)
        faces = [f for f in bm.faces if all(reg(v.co) for v in f.verts)]
        geom = list({v for f in faces for v in f.verts}) + list({e for f in faces for e in f.edges}) + faces
        bmesh.ops.bisect_plane(bm, geom=geom, plane_co=co, plane_no=no)
        side = (lambda c: (c - co).dot(no) < -1e-6) if keep_pos else (lambda c: (c - co).dot(no) > 1e-6)
        bmesh.ops.delete(bm, geom=[v for v in bm.verts if reg(v.co) and side(v.co)], context='VERTS')
    for v in bm.verts:
        if v not in pre:
            v[orig] = 0
    if shape:
        shape(bm)
    if protect:                            # the armpit apex: no folded-over faces
        left = untangle(bm, ctx, gap, lambda c: True, max_iters=60)
        # then flatten the apex itself (all families together), back off the skin
        apex = [v for v in bm.verts if protect(v.co) and not v.is_boundary]
        for _ in range(25):
            new = {v: v.co.lerp(sum((e.other_vert(v).co for e in v.link_edges), V()) / len(v.link_edges), 0.5)
                   for v in apex}
            for v, c in new.items():
                p_, n_, _, _ = ctx.bvh.find_nearest(c)
                g_ = gap(c) if callable(gap) else gap
                if p_ is not None and (c - p_).dot(n_) < g_:
                    c = p_ + n_ * g_
                v.co = c
        left = untangle(bm, ctx, gap, lambda c: True, max_iters=30)
        if left:
            print(f"[sbp] {name}: {left} folds left")
    if post:
        post(bm)
    if keep_min is not None:
        for v in bm.verts:
            v.co.z = max(v.co.z, keep_min)
    bm.to_mesh(me)
    bm.free()
    transfer_weights(ctx, o)
    for p in me.polygons:
        p.use_smooth = True
        p.material_index = 0
    me.materials.clear()
    me.materials.append(mat(color))
    if solid:
        s = o.modifiers.new("Solidify", 'SOLIDIFY')
        s.thickness, s.offset = solid[0], 1.0
        s.use_rim_only = solid[1]
        s.use_even_offset = False
        s.material_offset_rim = 0
    a = o.modifiers.new("Armature", 'ARMATURE')
    a.object = ctx.rig
    o.parent = ctx.rig
    return o


def transfer_weights(ctx, o):
    """Weights from the body surface right under each garment vertex (corner weights of the nearest body
    face, inverse-distance blended), so cloth and skin under it move together in every pose."""
    bme = ctx.body.data
    for g in list(o.vertex_groups):
        o.vertex_groups.remove(g)
    groups = {n: o.vertex_groups.new(name=n) for n in ctx.names.values()}
    polys = bme.polygons
    oa = o.data.attributes.get("orig")
    sfam = ctx.src[o.get("sbp_source", "body")][2]
    for v in o.data.vertices:
        org = oa.data[v.index].value - 1 if oa else -1
        if org >= 0:
            tree, fpolys = ctx.fam_bvh[sfam[org]]
            p, _, fi, _ = tree.find_nearest(v.co)
            corners = fpolys[fi] if fi is not None else None
        else:
            p, _, fi, _ = ctx.bvh.find_nearest(v.co)
            corners = polys[fi].vertices if fi is not None else None
        if corners is None:
            continue
        acc = {}
        ws = [1.0 / max((bme.vertices[c].co - p).length, 1e-5) for c in corners]
        tot = sum(ws)
        for c, wc in zip(corners, ws):
            for gname, w in ctx.w[c].items():
                if gname.startswith("covered"):      # viewport-mask groups are not weights
                    continue
                acc[gname] = acc.get(gname, 0.0) + w * wc / tot
        norm = sum(acc.values()) or 1.0
        for gname, w in acc.items():
            if w / norm > 0.002:
                groups[gname].add([v.index], w / norm, 'REPLACE')


# ---------------------------------------------------------------- jacket pattern remesh
ARMHOLE = {sx: (V((0.168 * sx, 0.0, 1.21)), V((0.9943 * sx, 0.0, -0.1067))) for sx in (1, -1)}
HEM_Z = 0.915


def _is_sleeve(c, sx, margin=0.0):
    """sleeve side of the armhole (A-pose): beyond the armhole plane (+margin) up top, the arm tube lower
    down. margin < 0 grows the sleeve panel onto the body, > 0 shrinks it."""
    if c.x * sx < 0.10:
        return False
    if c.z > 1.10:
        a, n = ARMHOLE[sx]
        return (c - a).dot(n) > margin
    return c.x * sx > 0.21


def _cut(bm, co, no, keep_pos, region=None):
    co, no = V(co), V(no).normalized()
    reg = region or (lambda c: True)
    faces = [f for f in bm.faces if all(reg(v.co) for v in f.verts)]
    geom = list({v for f in faces for v in f.verts}) + list({e for f in faces for e in f.edges}) + faces
    bmesh.ops.bisect_plane(bm, geom=geom, plane_co=co, plane_no=no)
    side = (lambda c: (c - co).dot(no) < -1e-6) if keep_pos else (lambda c: (c - co).dot(no) > 1e-6)
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if reg(v.co) and side(v.co)], context='VERTS')


def _panel_quads(ctx, src_me, keep, target, name, outward=None):
    """one panel: faces of src_me whose verts satisfy keep -> thick closed shell -> voxel -> QuadriFlow ->
    outer surface only. Returns a bmesh of quads lying (approximately) on the panel."""
    bm = bmesh.new()
    bm.from_mesh(src_me)
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if not all(keep(v.co) for v in f.verts)], context='FACES')
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context='VERTS')
    panel_tree = BVHTree.FromBMesh(bm)
    bm.normal_update()
    inner = bm.copy()                       # the inner skin the solidify below will build (-normal side)
    for v in inner.verts:
        v.co -= v.normal * 0.024
    inner_tree = BVHTree.FromBMesh(inner)
    inner.free()
    m = bpy.data.meshes.new("_panel_" + name)
    bm.to_mesh(m)
    bm.free()
    o = bpy.data.objects.new("_panel_" + name, m)
    coll().objects.link(o)
    ctx_ = dict(object=o, active_object=o, selected_objects=[o], selected_editable_objects=[o])
    so = o.modifiers.new("S", 'SOLIDIFY')
    so.thickness, so.offset, so.use_even_offset = 0.024, -1.0, False
    with bpy.context.temp_override(**ctx_):
        bpy.ops.object.modifier_apply(modifier="S")
    o.data.remesh_voxel_size = 0.003
    with bpy.context.temp_override(**ctx_):
        bpy.ops.object.voxel_remesh()
    _keep_largest(o)
    sm = o.modifiers.new("C", 'CORRECTIVE_SMOOTH')
    sm.factor, sm.iterations, sm.use_only_smooth = 0.5, 6, True
    with bpy.context.temp_override(**ctx_):
        bpy.ops.object.modifier_apply(modifier="C")
        r = bpy.ops.object.quadriflow_remesh(target_faces=target, use_preserve_sharp=False, smooth_normals=True,
                                             seed=5)
    if 'FINISHED' not in r:
        raise RuntimeError(f"QuadriFlow failed on panel {name}")
    out = bmesh.new()
    out.from_mesh(o.data)
    bpy.data.objects.remove(o, do_unlink=True)
    bpy.data.meshes.remove(m) if m.users == 0 else None
    out.normal_update()
    # keep the OUTER skin of the thick shell (decided by distance to the outer vs inner skin: fold-proof)
    kill = []
    for f in out.faces:                    # outer skin = nearer the panel than its inner offset, and on it
        c = f.calc_center_median()
        if outward is not None:            # a body under it: the outer skin faces away from that body
            q, n, _, _ = outward.find_nearest(c)
            if q is None or f.normal.dot(n) < 0.2 or (c - q).dot(n) < 0.0:
                kill.append(f)
            continue
        _, _, _, d_out = panel_tree.find_nearest(c)
        _, _, _, d_in = inner_tree.find_nearest(c)
        if d_out is None or d_in is None or d_out > 0.010 or d_out >= d_in:
            kill.append(f)
    bmesh.ops.delete(out, geom=kill, context='FACES')
    bmesh.ops.delete(out, geom=[v for v in out.verts if not v.link_faces], context='VERTS')
    # NOT projected back onto the old surface (that copied its armpit/shoulder folds): the voxel + QuadriFlow
    # surface is already smooth; only a gentle relax here, the body gap / shirt clearance come after
    for _ in range(3):
        bmesh.ops.smooth_vert(out, verts=[v for v in out.verts if not v.is_boundary], factor=0.4,
                              use_axis_x=True, use_axis_y=True, use_axis_z=True)
    return out


def _keep_largest_bm(bm):
    seen, best = set(), []
    for v in bm.verts:
        if v in seen:
            continue
        st, comp = [v], []
        seen.add(v)
        while st:
            x = st.pop()
            comp.append(x)
            for e in x.link_edges:
                y = e.other_vert(x)
                if y not in seen:
                    seen.add(y)
                    st.append(y)
        if len(comp) > len(best):
            best = comp
    keep = set(best)
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if v not in keep], context='VERTS')


def _keep_largest(o):
    bm = bmesh.new()
    bm.from_mesh(o.data)
    seen, best = set(), []
    for v in bm.verts:
        if v in seen:
            continue
        st, comp = [v], []
        seen.add(v)
        while st:
            x = st.pop()
            comp.append(x)
            for e in x.link_edges:
                y = e.other_vert(x)
                if y not in seen:
                    seen.add(y)
                    st.append(y)
        if len(comp) > len(best):
            best = comp
    keep = set(best)
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if v not in keep], context='VERTS')
    bm.to_mesh(o.data)
    bm.free()


def jacket_uvs(o, ctx):
    """Cylindrical garment UVs at one texel density: the body panel round the vertical torso axis (the open
    front is the seam, grain vertical), each sleeve round its arm axis (seam on the underside). Islands are
    laid out side by side and scaled into 0..1 together."""
    import bmesh
    me = o.data
    bm = bmesh.new()
    bm.from_mesh(me)
    uv = bm.loops.layers.uv.verify()
    rig = ctx.rig.data.bones
    axes = {}
    for sx, s in ((1, "l"), (-1, "r")):
        sh = rig[f"upper_arm_{s}"].head_local
        wr = rig[f"lower_arm_{s}"].tail_local
        axes[sx] = (sh, (wr - sh).normalized())
    # island membership per face (sleeve if its centre is beyond the armhole plane / on the arm)
    def island(f):
        c = f.calc_center_median()
        for sx in (1, -1):
            if _is_sleeve(c, sx):
                return sx
        return 0
    raw = {}
    for f in bm.faces:
        isl = island(f)
        pts = []
        for l in f.loops:
            p = l.vert.co
            if isl == 0:
                th = math.atan2(p.x, p.y)                 # 0 = back centre, +-pi = front (the opening)
                pts.append([th * 0.17, p.z])              # torso radius ~0.17 m -> metres along the surface
            else:
                a, d = axes[isl]
                t = (p - a).dot(d)
                r = (p - a) - d * t
                up = V((0, 0, 1)) - d * d.z
                up.normalize()
                side = d.cross(up)
                ang = math.atan2(r.dot(side) * isl, r.dot(up))   # 0 = top of the arm, +-pi = underside
                pts.append([ang * 0.055, -t])             # arm radius ~0.055 m
        # unwrap across the seam within a face
        us = [q[0] for q in pts]
        span = 0.17 * math.pi if isl == 0 else 0.055 * math.pi
        if max(us) - min(us) > span:
            for q in pts:
                if q[0] < 0:
                    q[0] += 2 * span
        raw[f] = (isl, pts)
    # lay the islands out side by side
    ext = {}
    for f, (isl, pts) in raw.items():
        e = ext.setdefault(isl, [1e9, 1e9, -1e9, -1e9])
        for u_, v_ in pts:
            e[0], e[1], e[2], e[3] = min(e[0], u_), min(e[1], v_), max(e[2], u_), max(e[3], v_)
    off, x = {}, 0.0
    for isl in (0, 1, -1):
        if isl in ext:
            off[isl] = (x - ext[isl][0], -ext[isl][1])
            x += ext[isl][2] - ext[isl][0] + 0.02
    size = max(x, max(e[3] - e[1] for e in ext.values()))
    for f, (isl, pts) in raw.items():
        ox, oy = off[isl]
        for l, (u_, v_) in zip(f.loops, pts):
            l[uv].uv = ((u_ + ox) / size, (v_ + oy) / size)
    bm.to_mesh(me)
    bm.free()


def _posed_mesh(o):
    """o's mesh as the armature poses it now (every other modifier off), same vertex order."""
    off = [m for m in o.modifiers if m.type != 'ARMATURE' and m.show_viewport]
    for m in off:
        m.show_viewport = False
    bpy.context.view_layer.update()
    dg = bpy.context.evaluated_depsgraph_get()
    me = bpy.data.meshes.new_from_object(o.evaluated_get(dg))
    for m in off:
        m.show_viewport = True
    return me


def _unskin(o, rig):
    """inverse linear-blend skinning: o's mesh holds POSED positions + its weights; move every vertex to
    the rest position that the armature maps onto it (exact for LBS, the armature modifier's mode)."""
    mats = {pb.name: pb.matrix @ pb.bone.matrix_local.inverted() for pb in rig.pose.bones}
    names = {g.index: g.name for g in o.vertex_groups}
    for v in o.data.vertices:
        acc, tot = None, 0.0
        for g in v.groups:
            m = mats.get(names[g.group])
            if m is None or g.weight <= 0.0:
                continue
            acc = m * g.weight if acc is None else acc + m * g.weight
            tot += g.weight
        if acc is None:
            continue
        v.co = (acc * (1.0 / tot)).inverted() @ v.co


def _iso_cut(bm, f, level):
    """split bm along the iso-line f(v) = level (f: {vert: value}, kept up to date for new verts);
    returns the iso vertices (their connecting edges form the seam line)."""
    for v in bm.verts:
        if abs(f[v] - level) < 1e-7:
            f[v] = level + 1e-6
    iso = set()
    for e in list(bm.edges):
        a, b = e.verts
        fa, fb = f[a], f[b]
        if (fa - level) * (fb - level) < 0:
            _, nv = bmesh.utils.edge_split(e, a, (level - fa) / (fb - fa))
            f[nv] = level
            iso.add(nv)
    for face in list(bm.faces):
        vs = [v for v in face.verts if v in iso]
        if len(vs) == 2:
            bmesh.ops.connect_verts(bm, verts=vs)
    return iso


def _plane_seam(bm, co, no, region):
    """bisect the faces whose verts all satisfy region(co) on a plane and mark the new line a seam."""
    co, no = V(co), V(no).normalized()
    faces = [f for f in bm.faces if all(region(v.co) for v in f.verts)]
    geom = list({v for f in faces for v in f.verts}) + list({e for f in faces for e in f.edges}) + faces
    bmesh.ops.bisect_plane(bm, geom=geom, plane_co=co, plane_no=no)
    for e in bm.edges:
        if all(abs((v.co - co).dot(no)) < 1e-5 and region(v.co) for v in e.verts):
            e.seam = True


def _pattern_seams(o, rig):
    """garment seams on the POSED (T) jacket, as a tailor places them: armholes (where the sleeve's arm
    weight crosses 1/2 - a smooth loop round the shoulder and the open armpit), sleeve undersides, and
    side + shoulder seams splitting the body into two fronts and a back."""
    bm = bmesh.new()
    bm.from_mesh(o.data)
    dl = bm.verts.layers.deform.active
    gi = {g.name: g.index for g in o.vertex_groups}
    arm = {sx: [gi[n] for n in gi if n.startswith(("upper_arm", "lower_arm", "hand", "thumb", "index",
                                                        "middle", "ring", "pinky"))
                and n.endswith("_l" if sx == 1 else "_r")] for sx in (1, -1)}
    for e in bm.edges:
        e.seam = False
    sleeve = {}
    for sx in (1, -1):
        f = {v: sum(v[dl].get(i, 0.0) for i in arm[sx]) for v in bm.verts}
        for _ in range(12):                    # a smooth field -> a smooth armhole line
            f = {v: 0.5 * f[v] + 0.5 * sum(f[e.other_vert(v)] for e in v.link_edges) / max(len(v.link_edges), 1)
                 for v in bm.verts}
        iso = _iso_cut(bm, f, 0.5)
        for e in bm.edges:
            if e.verts[0] in iso and e.verts[1] in iso:
                e.seam = True
        sleeve[sx] = {v for v in bm.verts if f.get(v, 0.0) >= 0.5}
        # underside: the vertical plane through the arm axis, lower half of the sleeve
        pb = rig.pose.bones["upper_arm_" + ("l" if sx == 1 else "r")]
        h, d = pb.head.copy(), (pb.tail - pb.head).normalized()
        up = (V((0, 0, 1)) - d * d.z).normalized()
        sv = sleeve[sx]
        _plane_seam(bm, h, d.cross(up), lambda c, h=h, up=up, sx=sx: (c - h).dot(up) < 0 and c.x * sx > 0.15
                    and (c - h).dot(d) > -0.02)
        sleeve[sx] = {v for v in bm.verts if v in sv or (v.co - h).dot(d) > 0.06}
    # side + shoulder seams: plane through the torso's side line
    side = sorted(v.co.y for v in bm.verts if 0.14 < abs(v.co.x) < 0.19 and v.co.z < 1.15)
    c = side[len(side) // 2] if side else 0.0
    insl = set().union(*sleeve.values())
    near = {v for v in bm.verts if v in insl}
    _plane_seam(bm, (0, c, 0), (0, 1, 0),
                lambda p: 0.085 < abs(p.x) < 0.205 and p.z < 1.47 and
                not any(_near_sleeve(p, sx, rig) for sx in (1, -1)))
    # weld the slivers the cuts leave where two seam lines meet (seam flags survive on the kept edges)
    bmesh.ops.remove_doubles(bm, verts=bm.verts[:], dist=0.0015)
    bmesh.ops.dissolve_degenerate(bm, edges=bm.edges[:], dist=0.0005)
    bm.to_mesh(o.data)
    bm.free()


def _near_sleeve(p, sx, rig):
    pb = rig.pose.bones["upper_arm_" + ("l" if sx == 1 else "r")]
    h, d = pb.head, (pb.tail - pb.head).normalized()
    return (p - h).dot(d) > 0.035


def _t_pose(rig):
    """{bone: matrix_basis} of the T pose (action SB_pose_T, frame 1)."""
    from mathutils import Quaternion
    act = bpy.data.actions.get("SB_pose_T")
    out = {}
    if act is None:
        raise RuntimeError("no SB_pose_T action (run sbp_build.pose_T first)")
    curves = act.fcurves if hasattr(act, "fcurves") else [c for l in act.layers for st in l.strips
                                                           for cb in st.channelbags for c in cb.fcurves]
    q = {}
    for fc in curves:
        if fc.data_path.endswith(".rotation_quaternion"):
            name = fc.data_path.split('"')[1]
            q.setdefault(name, [1.0, 0.0, 0.0, 0.0])[fc.array_index] = fc.evaluate(1)
    for pb in rig.pose.bones:
        out[pb.name] = Quaternion(q[pb.name]).to_matrix().to_4x4() if pb.name in q else Matrix.Identity(4)
    return out


class _Posed:
    """with _Posed(rig): the rig holds the T pose inside the block (build_outfit keeps it at rest)."""

    def __init__(self, rig):
        self.rig = rig

    def __enter__(self):
        r = self.rig
        self.keep = {pb.name: pb.matrix_basis.copy() for pb in r.pose.bones}
        self.prev = r.data.pose_position
        r.data.pose_position = 'POSE'
        t = _t_pose(r)
        for pb in r.pose.bones:
            pb.matrix_basis = t[pb.name]
        bpy.context.view_layer.update()
        return self

    def __exit__(self, *a):
        r = self.rig
        for pb in r.pose.bones:
            pb.matrix_basis = self.keep[pb.name]
        r.data.pose_position = self.prev
        bpy.context.view_layer.update()
        return False


def _uv_grain(o):
    """rotate every UV island so the fabric grain runs along V: the island's 3D height gradient for torso
    panels, the outward arm axis (T pose: |x|) for sleeves. Mesh must hold the T-pose positions."""
    bm = bmesh.new()
    bm.from_mesh(o.data)
    uv = bm.loops.layers.uv.active
    seen, islands = set(), []
    for f in bm.faces:
        if f in seen:
            continue
        st, isl = [f], []
        seen.add(f)
        while st:
            x = st.pop()
            isl.append(x)
            for e in x.edges:
                if e.seam or e.is_boundary:
                    continue
                for y in e.link_faces:
                    if y not in seen:
                        seen.add(y)
                        st.append(y)
        islands.append(isl)
    for isl in islands:
        loops = [l for f in isl for l in f.loops]
        cx = sum(abs(l.vert.co.x) for l in loops) / len(loops)
        sleeve = cx > 0.26
        val = (lambda c: abs(c.x)) if sleeve else (lambda c: c.z)
        # least squares val ~ a u + b v + c
        n = len(loops)
        mu = sum(l[uv].uv.x for l in loops) / n
        mv = sum(l[uv].uv.y for l in loops) / n
        mz = sum(val(l.vert.co) for l in loops) / n
        suu = sum((l[uv].uv.x - mu) ** 2 for l in loops)
        svv = sum((l[uv].uv.y - mv) ** 2 for l in loops)
        suv = sum((l[uv].uv.x - mu) * (l[uv].uv.y - mv) for l in loops)
        suz = sum((l[uv].uv.x - mu) * (val(l.vert.co) - mz) for l in loops)
        svz = sum((l[uv].uv.y - mv) * (val(l.vert.co) - mz) for l in loops)
        det = suu * svv - suv * suv
        if abs(det) < 1e-12:
            continue
        ga = (suz * svv - svz * suv) / det
        gb = (svz * suu - suz * suv) / det
        phi = math.atan2(ga, gb)                # rotate (ga, gb) onto +V
        c_, s_ = math.cos(phi), math.sin(phi)
        for l in loops:
            du, dv = l[uv].uv.x - mu, l[uv].uv.y - mv
            l[uv].uv = (mu + du * c_ - dv * s_, mv + du * s_ + dv * c_)
    bm.to_mesh(o.data)
    bm.free()


def jacket_unwrap(o, rig):
    """UVs unwrapped from the T-pose shape (the reference pose: undistorted armpit), along the seams."""
    rest = [v.co.copy() for v in o.data.vertices]
    with _Posed(rig):
        me = _posed_mesh(o)
    posed = [v.co.copy() for v in me.vertices]
    bpy.data.meshes.remove(me)
    for v, co in zip(o.data.vertices, posed):
        v.co = co
    vl = bpy.context.view_layer
    for x in vl.objects:
        x.select_set(False)
    vl.objects.active = o
    o.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    bpy.ops.mesh.select_all(action='SELECT')
    bpy.ops.uv.unwrap(method='ANGLE_BASED', margin=0.01)
    bpy.ops.uv.select_all(action='SELECT')
    try:                                       # even out the area scale (shoulder cap, chest)
        bpy.ops.uv.minimize_stretch(iterations=300, blend=0.0, fill_holes=True)
        bpy.ops.object.mode_set(mode='OBJECT')
        _uv_grain(o)
        bpy.ops.object.mode_set(mode='EDIT')
        bpy.ops.mesh.select_all(action='SELECT')
        bpy.ops.uv.select_all(action='SELECT')
        bpy.ops.uv.pack_islands(margin=0.01, rotate=False)
    except RuntimeError as e:
        print("[sbp] minimize_stretch skipped:", e)
    bpy.ops.object.mode_set(mode='OBJECT')
    o.select_set(False)
    for v, co in zip(o.data.vertices, rest):
        v.co = co


def remesh_jacket(ctx, lapels, neck_co, neck_no, elbow, fdir, faces=2400):   # 3800 -> 2400 (budget pass)
    """retopologize the jacket IN THE T POSE (the reference pose: armpit open, nothing folded - in the A
    rest pose the sleeve and the torso cloth fold into each other under the arm, and a retopo there bakes
    the fold in), weight it from the posed old jacket, then inverse-skin it back to the rest pose and cut
    the openings there."""
    jacket = bpy.data.objects["SBP_Jacket"]
    rig = ctx.rig
    pose = _Posed(rig).__enter__()
    posed = _posed_mesh(jacket)
    ref = bpy.data.objects.new("_jacket_ref", posed)        # posed shape + the old weights
    coll().objects.link(ref)
    names = {g.index: g.name for g in jacket.vertex_groups}
    for g in jacket.vertex_groups:
        ref.vertex_groups.new(name=g.name)
    for v in jacket.data.vertices:
        for g in v.groups:
            ref.vertex_groups[names[g.group]].add([v.index], g.weight, 'REPLACE')
    body_me = _posed_mesh(ctx.body)
    bbm = bmesh.new()
    bbm.from_mesh(body_me)
    body_tree = BVHTree.FromBMesh(bbm)
    # the drape surface: the posed body with its skinning folds relaxed (the T pose bulges the skin into a
    # fold at the front deltoid; cloth spans over it, it does not copy it)
    shp = [rig.pose.bones[f"upper_arm_{s_}"].head.copy() for s_ in ("l", "r")]
    sz = [v for v in bbm.verts if min((v.co - h).length for h in shp) < 0.20]
    for _ in range(25):
        bmesh.ops.smooth_vert(bbm, verts=sz, factor=0.5, use_axis_x=True, use_axis_y=True, use_axis_z=True)
    drape_tree = BVHTree.FromBMesh(bbm)
    bbm.free()
    bpy.data.meshes.remove(body_me)

    def gap(v, g=0.009):
        """g off the drape surface, and never closer than 3 mm to the real skin."""
        for tree, d in ((drape_tree, g), (body_tree, 0.003)):
            q, n, _, _ = tree.find_nearest(v.co)
            if q is not None and (v.co - q).dot(n) < d:
                v.co = q + ((v.co - q) - n * (v.co - q).dot(n)) + n * d

    allp = _panel_quads(ctx, posed, lambda c: True, faces * 2, "jacket", outward=body_tree)
    _keep_largest_bm(allp)
    # pinholes deep in the armpit (the outward test is ambiguous where arm and torso face each other)
    filled = bmesh.ops.holes_fill(allp, edges=allp.edges[:], sides=16)["faces"]
    if filled:
        tri = bmesh.ops.triangulate(allp, faces=filled, quad_method='BEAUTY', ngon_method='BEAUTY')["faces"]
        bmesh.ops.join_triangles(allp, faces=tri, angle_face_threshold=math.radians(40),
                                 angle_shape_threshold=math.radians(40))
    # the old jacket creased where the deltoid meets the chest (T pose): relax the shoulders hard, holding
    # the body gap every pass so the cap keeps its shape instead of shrinking onto the skin
    zone = [v for v in allp.verts if not v.is_boundary and min((v.co - h).length for h in shp) < 0.16]
    for _ in range(20):
        bmesh.ops.smooth_vert(allp, verts=zone, factor=0.5, use_axis_x=True, use_axis_y=True, use_axis_z=True)
        for v in zone:
            gap(v)
    for _ in range(2):                         # body gap (>= 9 mm) on the POSED body
        for v in allp.verts:
            gap(v)
        bmesh.ops.smooth_vert(allp, verts=[v for v in allp.verts if not v.is_boundary], factor=0.3,
                              use_axis_x=True, use_axis_y=True, use_axis_z=True)
    # clearance over the shirt / trousers / belt, also in the T pose (pushing the rest pose's folded
    # armpit cloth out instead bent a ridge into the T shape along the armhole)
    keep_outside(["SBP_Undershirt", "SBP_Trousers", "SBP_Belt"], 0.004, posed=True)(allp)
    new = bpy.data.meshes.new("SBP_Jacket_new")
    allp.to_mesh(new)
    allp.free()
    old_me = jacket.data
    jacket.data = new
    bpy.data.meshes.remove(old_me)
    jacket.data.name = "SBP_Jacket"
    for g in list(jacket.vertex_groups):
        jacket.vertex_groups.remove(g)
    weights_from(jacket, ref, maxdist=0.08)                 # both in the posed space
    # every weight edit BEFORE the inverse skin (a weight changed after it bends the T shape): a gradual
    # arm -> torso transition round each shoulder, and no leg weights (they pinched the hem)
    sh = [rig.pose.bones[f"upper_arm_{s_}"].head.copy() for s_ in ("l", "r")]
    blur_weights(jacket, lambda c: min((c - h).length for h in sh) < 0.17, iters=14)
    move_weights(jacket, ("upper_leg_l", "upper_leg_r"), "hips")
    _pattern_seams(jacket, rig)                             # also posed (T) space
    _unskin(jacket, rig)
    bpy.data.objects.remove(ref, do_unlink=True)
    bpy.data.meshes.remove(posed)
    pose.__exit__()

    # openings, in the rest pose (torso planes: the T pose moves only the arms)
    gbm = bmesh.new()
    gbm.from_mesh(jacket.data)
    _cut(gbm, (0, 0, HEM_Z + 0.003), (0, 0, 1), True)
    for co, no, keep_pos, reg in lapels:
        _cut(gbm, co + no * 0.003, no, keep_pos, reg)
    _cut(gbm, neck_co - neck_no * 0.003, neck_no, False, lambda c: abs(c.x) < 0.22 and c.z > 1.36)
    for sx in (1, -1):
        _cut(gbm, elbow[sx] + fdir[sx] * 0.077, fdir[sx], False, lambda c, sx=sx: c.x * sx > 0.2)
    bmesh.ops.remove_doubles(gbm, verts=gbm.verts[:], dist=0.001)   # slivers left by the opening cuts
    for _ in range(6):                         # even edges along every opening
        new_co = {}
        for v in gbm.verts:
            if not v.is_boundary:
                continue
            nb = [e.other_vert(v).co for e in v.link_edges if e.is_boundary]
            if len(nb) == 2:
                new_co[v] = v.co.lerp((nb[0] + nb[1]) / 2, 0.5)
        for v, c in new_co.items():
            v.co = c
    bmesh.ops.recalc_face_normals(gbm, faces=gbm.faces)
    gbm.to_mesh(jacket.data)
    gbm.free()
    for p in jacket.data.polygons:
        p.use_smooth = True
    jacket.data.materials.clear()
    jacket.data.materials.append(mat("jacket"))
    return jacket


def untangle(bm, ctx, gap, zone, max_iters=40, fold_deg=75.0):
    """resolve folded-over faces in `zone` (the armpit apex, where arm-side and torso-side cloth meet):
    relax the folded vertices + their 1-ring together (ignoring families) until no edge folds past
    fold_deg, keeping them off the skin. Returns the number of folds left."""
    lim = math.radians(fold_deg)
    for _ in range(max_iters):
        bm.normal_update()
        bad = set()
        for e in bm.edges:
            if len(e.link_faces) == 2 and e.calc_face_angle(0) > lim and all(zone(v.co) for v in e.verts):
                bad.update(e.verts)
        if not bad:
            return 0
        ring = set(bad)
        for v in bad:
            ring.update(e.other_vert(v) for e in v.link_edges)
        new = {}
        for v in ring:
            if v.is_boundary:
                continue
            nb = [e.other_vert(v).co for e in v.link_edges]
            new[v] = v.co.lerp(sum(nb, V()) / len(nb), 0.5)
        for v, c in new.items():
            p, n, _, _ = ctx.bvh.find_nearest(c)
            g = gap(c) if callable(gap) else gap
            if p is not None and (c - p).dot(n) < 0.6 * g:
                c = p + n * g
            v.co = c
    bm.normal_update()
    return sum(1 for e in bm.edges if len(e.link_faces) == 2 and e.calc_face_angle(0) > lim
               and all(zone(v.co) for v in e.verts))


def weights_from(dst, src, maxdist=0.05, zone=None):
    """inner garment `dst` takes the weights of the nearest point of outer garment `src` (corner weights
    of the nearest face, inverse-distance blended): both deform identically in every pose, so the inner
    one can never poke through. Vertices farther than maxdist keep their own weights."""
    import bmesh
    bm = bmesh.new()
    bm.from_mesh(src.data)
    tree = BVHTree.FromBMesh(bm)
    bm.free()
    sn = {g.index: g.name for g in src.vertex_groups}
    sw = [{sn[g.group]: g.weight for g in v.groups} for v in src.data.vertices]
    polys = src.data.polygons
    for v in dst.data.vertices:
        if zone is not None and not zone(v.co):
            continue
        p, _, fi, d = tree.find_nearest(v.co)
        if p is None or d > maxdist:
            continue
        corners = polys[fi].vertices
        ws = [1.0 / max((src.data.vertices[c].co - p).length, 1e-5) for c in corners]
        tot = sum(ws)
        acc = {}
        for c, wc in zip(corners, ws):
            for g, w in sw[c].items():
                acc[g] = acc.get(g, 0.0) + w * wc / tot
        for g in dst.vertex_groups:
            g.remove([v.index])
        for g, w in acc.items():
            if w > 0.002:
                (dst.vertex_groups.get(g) or dst.vertex_groups.new(name=g)).add([v.index], w, 'REPLACE')


def spatial_blend_weights(o, zone, radius=0.025, iters=3):
    """average weights over every vertex within `radius` (any island): across an overlapped seam the two
    panels share one weight field and move together."""
    from mathutils.kdtree import KDTree
    me = o.data
    names = {g.index: g.name for g in o.vertex_groups}
    W = [{names[g.group]: g.weight for g in v.groups} for v in me.vertices]
    kd = KDTree(len(me.vertices))
    for v in me.vertices:
        kd.insert(v.co, v.index)
    kd.balance()
    act = [v.index for v in me.vertices if zone(v.co)]
    for _ in range(iters):
        new = {}
        for i in act:
            acc, tot = {}, 0.0
            for _, j, d in kd.find_range(me.vertices[i].co, radius):
                k = 1.0 - d / radius
                tot += k
                for g, w in W[j].items():
                    acc[g] = acc.get(g, 0.0) + w * k
            s_ = sum(acc.values()) or 1.0
            new[i] = {g: w / s_ for g, w in acc.items() if w / s_ > 0.002}
        for i, d in new.items():
            W[i] = d
    for i in act:
        for g in o.vertex_groups:
            g.remove([i])
        for g, w in W[i].items():
            (o.vertex_groups.get(g) or o.vertex_groups.new(name=g)).add([i], w, 'REPLACE')


def move_weights(o, sources, target):
    """add the weights of `sources` to `target` and drop them (per vertex)."""
    tg = o.vertex_groups.get(target) or o.vertex_groups.new(name=target)
    for v in o.data.vertices:
        add = 0.0
        for g in list(v.groups):
            name = o.vertex_groups[g.group].name
            if name in sources:
                add += g.weight
                o.vertex_groups[g.group].remove([v.index])
        if add > 0:
            cur = next((g.weight for g in v.groups if g.group == tg.index), 0.0)
            tg.add([v.index], cur + add, 'REPLACE')


def blur_weights(o, zone, iters=6):
    """average each vertex's weights with its mesh neighbours inside `zone` (e.g. the armpit), so the
    arm-to-torso transition is gradual instead of alternating vertex by vertex."""
    import bmesh
    me = o.data
    names = {g.index: g.name for g in o.vertex_groups}
    W = [{names[g.group]: g.weight for g in v.groups} for v in me.vertices]
    nb = [[] for _ in me.vertices]
    for e in me.edges:
        a, b = e.vertices
        nb[a].append(b)
        nb[b].append(a)
    act = [i for i, v in enumerate(me.vertices) if zone(v.co)]
    for _ in range(iters):
        new = {}
        for i in act:
            acc = dict(W[i])
            for j in nb[i]:
                for g, w in W[j].items():
                    acc[g] = acc.get(g, 0.0) + w
            n = 1 + len(nb[i])
            tot = sum(acc.values()) or 1.0
            new[i] = {g: w / tot for g, w in acc.items() if w / n > 1e-3}
        for i, d in new.items():
            W[i] = d
    for i in act:
        for g in o.vertex_groups:
            g.remove([i])
        for g, w in W[i].items():
            o.vertex_groups[g].add([i], w, 'REPLACE')


def _collar(ctx, neck_co, neck_no, height=0.040, flare=-0.006, rows=4):
    """Stand collar grown OUT OF the jacket's own neckline edge (same mesh, same thickness, no seam):
    the boundary chain along the neckline (left lapel -> round the back -> right lapel) is extruded in
    `rows` rows up the neck, leaning in by `flare`, front corners rounded, never closer to the shirt than
    its thickness + 0.5 mm."""
    import bmesh
    drop("SBP_JacketCollar")
    jacket = bpy.data.objects["SBP_Jacket"]
    bm = bmesh.new()
    bm.from_mesh(jacket.data)
    cy = 0.012
    on = lambda v: abs((v.co - neck_co).dot(neck_no)) < 0.004 and abs(v.co.x) < 0.2
    bedges = [e for e in bm.edges if e.is_boundary and all(on(v) for v in e.verts)]
    adj = {}
    for e in bedges:
        a_, b_ = e.verts
        adj.setdefault(a_, []).append(b_)
        adj.setdefault(b_, []).append(a_)
    # the chain: start at an end (a vertex with one neighbour), prefer the left lapel (+x)
    ends = [v for v, n in adj.items() if len(n) == 1]
    start = max(ends, key=lambda v: v.co.x) if ends else next(iter(adj))
    chain, prev, cur = [start], None, start
    while True:
        nxt = [n for n in adj[cur] if n is not prev and n not in chain]
        if not nxt:
            break
        prev, cur = cur, nxt[0]
        chain.append(cur)
    N = len(chain)
    # smoothed copy of the chain drives the upper rows (the base row stays on the jacket edge)
    sm_ = [v.co.copy() for v in chain]
    for _ in range(6):
        sm_ = [sm_[0]] + [(sm_[i - 1] + sm_[i] * 2 + sm_[i + 1]) / 4 for i in range(1, N - 1)] + [sm_[-1]]
    up = V((0, 0.04, 1)).normalized()
    shirt = _surface_bvh(["SBP_Undershirt"])
    grid = [chain]
    base_of = []
    for r in range(1, rows + 1):
        t = r / rows
        row = []
        for k, base in enumerate(chain):
            c = base.co.lerp(sm_[k], min(1.0, t * 2))
            rad = V((c.x, c.y - cy, 0)).normalized()
            end = min(k, N - 1 - k) / 3.0
            hk = height * min(1.0, 0.55 + 0.45 * min(end, 1.0))
            p = c + up * (hk * t) + rad * (flare * t * t)
            q, n, _, _ = ctx.bvh.find_nearest(p)
            hit, _, _, _ = shirt.ray_cast(q + n * 0.06, -n, 0.06)
            if hit is not None:
                need = (hit - q).dot(n) + 0.0045
                have = (p - q).dot(n)
                if have < need:
                    p += n * (need - have)
            nv = bm.verts.new(p)
            row.append(nv)
            base_of.append((nv, base.index))
        grid.append(row)
    for a_, b_ in zip(grid, grid[1:]):
        for k in range(N - 1):
            try:
                bm.faces.new((a_[k], a_[k + 1], b_[k + 1], b_[k]))
            except ValueError:
                pass
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    bm.verts.index_update()
    pairs = [(nv.index, bi) for nv, bi in base_of]
    bm.to_mesh(jacket.data)
    bm.free()
    for p in jacket.data.polygons:
        p.use_smooth = True
    # collar rows ride the neckline vertex they grow from (the rest of the jacket keeps its weights)
    names = {g.index: g.name for g in jacket.vertex_groups}
    base_w = {}
    for _, bi in pairs:
        if bi not in base_w:
            base_w[bi] = {names[g.group]: g.weight for g in jacket.data.vertices[bi].groups}
    for ni, bi in pairs:
        for gname, w in base_w[bi].items():
            jacket.vertex_groups[gname].add([ni], w, 'REPLACE')
    return jacket


class TorsoHull:
    """Cloth drape over the torso: per horizontal slice (1 cm) the 2D convex hull of the torso cross-section
    (trunk family only, arms excluded) - the outline a taut band of fabric takes. r(z, dir) = distance from
    the slice centre to the hull along a horizontal direction."""

    def __init__(self, ctx, z0=0.86, z1=1.46, step=0.01):
        from mathutils.geometry import convex_hull_2d
        me = ctx.body.data
        self.step, self.z0 = step, z0
        self.slices = []
        pts_all = [(v.co, ctx.fam[i]) for i, v in enumerate(me.vertices)]
        z = z0
        while z <= z1 + 1e-6:
            pts = [c for c, f in pts_all if f == "rest" and abs(c.z - z) < step * 0.75 and abs(c.x) < 0.24]
            if len(pts) >= 3:
                xy = [(c.x, c.y) for c in pts]
                hull = [xy[i] for i in convex_hull_2d(xy)]
                cx = sum(p[0] for p in hull) / len(hull)
                cy = sum(p[1] for p in hull) / len(hull)
                self.slices.append((z, hull, (cx, cy)))
            else:
                self.slices.append((z, None, None))
            z += step

    def _r(self, sl, d):
        z, hull, cen = sl
        if hull is None:
            return None
        cx, cy = cen
        best = None
        n = len(hull)
        for i in range(n):          # ray from the centre along d against each hull edge
            ax, ay = hull[i][0] - cx, hull[i][1] - cy
            bx, by = hull[(i + 1) % n][0] - cx, hull[(i + 1) % n][1] - cy
            ex, ey = bx - ax, by - ay
            den = d[0] * ey - d[1] * ex
            if abs(den) < 1e-12:
                continue
            t = (ax * ey - ay * ex) / den
            u = (ax * d[1] - ay * d[0]) / den
            if t > 0 and -1e-6 <= u <= 1 + 1e-6:
                best = t if best is None else max(best, t)
        return best

    def push(self, c, gap):
        """c moved radially (horizontally) so it lies >= gap outside the hull at its height."""
        k = (c.z - self.z0) / self.step
        i = int(math.floor(k))
        if i < 0 or i + 1 >= len(self.slices):
            return c
        f = k - i
        out = c.copy()
        res = []
        for sl in (self.slices[i], self.slices[i + 1]):
            if sl[1] is None:
                return c
            cx, cy = sl[2]
            dx, dy = c.x - cx, c.y - cy
            L = math.hypot(dx, dy)
            if L < 1e-6:
                return c
            d = (dx / L, dy / L)
            r = self._r(sl, d)
            if r is None:
                return c
            res.append((cx, cy, r, L))
        cx = res[0][0] * (1 - f) + res[1][0] * f
        cy = res[0][1] * (1 - f) + res[1][1] * f
        r = res[0][2] * (1 - f) + res[1][2] * f
        dx, dy = c.x - cx, c.y - cy
        L = math.hypot(dx, dy)
        if L < r + gap:
            s = (r + gap) / L
            out.x, out.y = cx + dx * s, cy + dy * s
        return out


class ColumnHull:
    """Vertical half of the drape: per 1 cm vertical strip (x), the convex hull of the torso's (z, y)
    profile. Cloth hangs from the chest ridge straight to the waist (no tuck under the pecs, abs bridged)
    and spans the small of the back. front(x, z) / back(x, z) = the hull's front-most / back-most y."""

    def __init__(self, ctx, x0=-0.20, x1=0.20, step=0.01, z0=0.86, z1=1.46):
        from mathutils.geometry import convex_hull_2d
        me = ctx.body.data
        self.x0, self.step = x0, step
        self.cols = []
        pts = [v.co for i, v in enumerate(me.vertices) if ctx.fam[i] == "rest" and z0 < v.co.z < z1]
        x = x0
        while x <= x1 + 1e-6:
            col = [(c.z, c.y) for c in pts if abs(c.x - x) < step * 0.75]
            if len(col) >= 3:
                h = [col[i] for i in convex_hull_2d(col)]
                self.cols.append(h)
            else:
                self.cols.append(None)
            x += step

    @staticmethod
    def _ys(h, z):
        ys = []
        n = len(h)
        for i in range(n):
            (za, ya), (zb, yb) = h[i], h[(i + 1) % n]
            if (za - z) * (zb - z) <= 0 and za != zb:
                ys.append(ya + (yb - ya) * (z - za) / (zb - za))
        return (min(ys), max(ys)) if ys else None

    def env(self, x, z):
        k = (x - self.x0) / self.step
        i = int(math.floor(k))
        if i < 0 or i + 1 >= len(self.cols) or self.cols[i] is None or self.cols[i + 1] is None:
            return None
        f = k - i
        a, b = self._ys(self.cols[i], z), self._ys(self.cols[i + 1], z)
        if a is None or b is None:
            return None
        return a[0] * (1 - f) + b[0] * f, a[1] * (1 - f) + b[1] * f

    def push(self, c, gap):
        e = self.env(c.x, c.z)
        if e is None:
            return c
        front, back = e
        mid = (front + back) / 2
        out = c.copy()
        if c.y < mid and c.y > front - gap:
            out.y = front - gap
        elif c.y >= mid and c.y < back + gap:
            out.y = back + gap
        return out


def hull_drape(ctx, gap, zone, iters=14):
    """shape hook: torso cloth on the convex drape (TorsoHull), then a light relax that never goes back
    inside it."""
    hull = ctx.hull if hasattr(ctx, "hull") else None
    if hull is None:
        ctx.hull = hull = TorsoHull(ctx)
        ctx.colhull = ColumnHull(ctx)
    colh = ctx.colhull

    def both(c, g):
        # the vertical (front/back) drape only where the cloth faces front or back: a vertex on the side of
        # the torso must never be pulled forward/backward onto the front/back profile
        k = int((c.z - hull.z0) / hull.step)
        if 0 <= k < len(hull.slices) and hull.slices[k][2] is not None:
            cx, cy = hull.slices[k][2]
            dx, dy = c.x - cx, c.y - cy
            L = math.hypot(dx, dy)
            if L > 1e-6 and abs(dy) / L > 0.75:
                c = colh.push(c, g)
        return hull.push(c, g)

    def hook(bm):
        act = [v for v in bm.verts if zone(v.co)]
        for v in act:
            g = gap(v.co) if callable(gap) else gap
            v.co = both(v.co, g)
        for _ in range(iters):
            new = {}
            for v in act:
                if v.is_boundary:
                    continue
                nb = [e.other_vert(v).co for e in v.link_edges]
                new[v] = v.co.lerp(sum(nb, V()) / len(nb), 0.6)
            for v, c in new.items():
                g = gap(c) if callable(gap) else gap
                v.co = both(c, g)
    return hook


def keep_outside(under, lift, posed=False):
    """shape hook: every vertex at least `lift` outside the garments in `under`, measured against the
    NEAREST point of their outer surface along its normal (local - never across the armpit)."""
    def hook(bm):
        surf = _surface_bvh(under, posed)
        for _ in range(2):
            for v in bm.verts:
                p, n, _, d = surf.find_nearest(v.co)
                if p is None or d > 0.05:
                    continue
                s_ = (v.co - p).dot(n)
                if s_ < lift:
                    v.co += n * (lift - s_)
    return hook


def wrap_over(ctx, under, lift, zone=None):
    """shape hook: every vertex sits `lift` outside the outermost garment beneath it (garments in
    `under`, each with its solidify thickness), measured along the body normal at that spot."""
    def hook(bm):
        surf = _surface_bvh(under)
        for v in bm.verts:
            if zone and not zone(v.co):
                continue
            p, n, _, _ = ctx.bvh.find_nearest(v.co)
            if p is None:
                continue
            hit, _, _, _ = surf.ray_cast(p + n * 0.08, -n, 0.08)
            if hit is None:
                continue
            need = (hit - p).dot(n) + lift
            have = (v.co - p).dot(n)
            if have < need:
                v.co += n * (need - have)
    return hook


# A pose = the rig's REST (bind) pose. The jacket is retopologized in the T pose and un-skinned into the rest pose,
# and linear blend skinning folds the underarm as the arm comes down: there the sleeve sank into the side panel,
# the undershirt and the armpit skin (user 2026-11-27: "putting our model in blender into A pose exposed some
# clipping in the underarms areas"). This last pass settles the layers in rest space, inner to outer.
REST_LAYERS = (   # garment, what lies beneath it, clearance between its base (inner) surface and their outer skin
    ("SBP_Undershirt", ("SB_Body",), 0.0015),
    ("SBP_Jacket", ("SB_Body", "SBP_Undershirt", "SBP_Trousers", "SBP_Belt"), 0.0015),
    ("SBP_Gloves", ("SB_Body",), 0.0010),
)


def _push_field(bm, need, iters=4):
    """need[i] = push vector a vertex must at least get. Spread it over the mesh (a pushed patch drags its rim
    along instead of leaving a step), never below a vertex's own need. Returns the moves to apply."""
    idx = {v: i for i, v in enumerate(bm.verts)}
    d = list(need)
    nbr = [[idx[e.other_vert(v)] for e in v.link_edges] for v in bm.verts]
    for _ in range(iters):
        nd = []
        for i, v in enumerate(bm.verts):
            if not nbr[i]:
                nd.append(d[i])
                continue
            avg = sum((d[j] for j in nbr[i]), V((0, 0, 0))) / len(nbr[i])
            s = d[i] * 0.5 + avg * 0.5
            nd.append(s if s.length >= need[i].length else need[i])
        d = nd
    return d


def _layer_needs(bm, surf, clear, reach=0.03):
    """push each vertex out of `surf` (outer skins beneath) to `clear` above it, along the nearest
    surface normal. Only within `reach` (local: never across the armpit to the other side of the hollow)."""
    out = []
    for v in bm.verts:
        p, n, _, dist = surf.find_nearest(v.co)
        if p is None or dist > reach:
            out.append(V((0, 0, 0)))
            continue
        s = (v.co - p).dot(n)
        out.append(n * (clear - s) if s < clear else V((0, 0, 0)))
    return out


def settle_rest(layers=REST_LAYERS, rounds=3):
    """resolve garment interpenetration in the REST (A) pose: each garment out of what lies beneath it, inner
    layers first. Returns {garment: vertices pushed}."""
    report = {}
    for name, under, clear in layers:
        o = bpy.data.objects[name]
        moved = 0
        for _ in range(rounds):
            surf = _surface_bvh(list(under))
            bm = bmesh.new()
            bm.from_mesh(o.data)
            need = _layer_needs(bm, surf, clear)
            n = sum(1 for m in need if m.length > 0)
            if n == 0:
                bm.free()
                break
            moved = max(moved, n)
            for v, m in zip(bm.verts, _push_field(bm, need)):
                v.co += m
            bm.to_mesh(o.data)
            bm.free()
        report[name] = moved
        o.data.update()
    return report


def refit_rest():
    """standalone: settle the layers in the rest pose and recompute the covered-skin mask, on the open scene
    (no rebuild). build_outfit() runs the same two steps at its end."""
    import types
    body, rig = bpy.data.objects[BODY], bpy.data.objects[RIG]
    saved = {pb.name: pb.matrix_basis.copy() for pb in rig.pose.bones}
    for pb in rig.pose.bones:
        pb.matrix_basis = Matrix.Identity(4)
    bpy.context.view_layer.update()
    try:
        rep = settle_rest()
        names = {g.index: g.name for g in body.vertex_groups}
        w = [{names[g.group]: g.weight for g in v.groups
              if g.weight > 0.001 and not names[g.group].startswith("covered")} for v in body.data.vertices]
        ctx = types.SimpleNamespace(body=body, rig=rig, w=w)
        _mask_covered_skin(ctx, ["SBP_Undershirt", "SBP_Jacket", "SBP_Trousers"],
                           extra=lambda c: c.z < BOOT_TOP - 0.012)
    finally:
        for pb in rig.pose.bones:
            pb.matrix_basis = saved.get(pb.name, Matrix.Identity(4))
        bpy.context.view_layer.update()
    return rep


def push_near(bm, pred_dist, amount):
    """push verts out along their normal by amount * falloff(dist) (dist from a hem etc.)"""
    bm.normal_update()
    for v in bm.verts:
        d = pred_dist(v.co)
        if d is not None and d < 1.0:
            v.co += v.normal * amount * (1 - d)


# budget pass. The eyes stay full resolution: collapsing them turned the iris edge into a jagged star.
HEAD_DECIMATE = {"SBP_Teeth": 0.18, "SBP_Gums": 0.2}
FULL_RES = ("SB_Eye_l", "SB_Eye_r")


def optimize_head():
    """non-destructive Decimate (collapse) on the eyes, teeth and gums, first in each stack."""
    for n in FULL_RES:
        o = bpy.data.objects.get(n)
        if o is not None and o.modifiers.get("Decimate"):
            o.modifiers.remove(o.modifiers["Decimate"])
    for n, r in HEAD_DECIMATE.items():
        o = bpy.data.objects.get(n)
        if o is None:
            continue
        d = o.modifiers.get("Decimate") or o.modifiers.new("Decimate", 'DECIMATE')
        d.decimate_type, d.ratio = 'COLLAPSE', r
        o.modifiers.move(o.modifiers.find("Decimate"), 0)


def build_outfit():
    ctx = Ctx()
    ctx.body.data.materials.clear()
    ctx.body.data.materials.append(mat("skin"))
    for p in ctx.body.data.polygons:
        p.material_index = 0
    rig = ctx.rig
    # pose must be at rest while building shells (they are cut in rest space)
    saved = {pb.name: pb.matrix_basis.copy() for pb in rig.pose.bones}
    for pb in rig.pose.bones:
        pb.matrix_basis = Matrix.Identity(4)
    bpy.context.view_layer.update()

    ARM = ("shoulder", "upper_arm", "lower_arm")
    HANDS = ("hand", "thumb", "index", "middle", "ring", "little")
    TRUNK = ("hips", "spine", "chest")
    LEGS = ("upper_leg", "lower_leg")
    FEET = ("foot", "toes")
    elbow = {1: ctx.head("lower_arm_l"), -1: ctx.head("lower_arm_r")}
    fdir = {1: ctx.dir("lower_arm_l"), -1: ctx.dir("lower_arm_r")}
    wrist = {1: ctx.head("hand_l"), -1: ctx.head("hand_r")}
    side = lambda c: 1 if c.x >= 0 else -1

    # neckline: tilted plane, dips at the front (z 1.44 at y -0.07), higher at the back (z 1.486 at y 0.06)
    NECK_CO, NECK_NO = V((0, 0, 1.465)), V((0, -0.35, 1.0)).normalized()
    NECK_REG = lambda c: abs(c.x) < 0.22 and c.z > 1.36

    # armpits: the cloth follows the body's own fold there (smoothing would web the hollow, which
    # tears into flaps when the arm lifts)
    def armpit(c, r=0.06):
        p = V((abs(c.x), c.y, c.z))
        d = V(((p.x - 0.165) / r, p.y / (r * 1.3), (p.z - 1.245) / (r * 1.5)))
        return d.length < 1.0

    def not_head_hands(i):
        return wsum(ctx, i, ("head", "neck")) < 0.5 and wsum(ctx, i, HANDS) < 0.5

    # ---------------- undershirt: crew neck, short sleeves, tucked in
    def us_pred(i, c):          # sleeveless (tank): under the jacket the sleeves are never seen, and
        return (0.90 < c.z < 1.56 and wsum(ctx, i, ("head",)) < 0.5 and   # they clipped at the armpit
                wsum(ctx, i, HANDS + ("upper_arm", "lower_arm")) < 0.35 and
                not armpit(c, 0.085) and   # roomy armholes: the edge sits well inside the jacket
                abs(c.x) < 0.172)          # and nothing of the shirt past the shoulder line

    def us_shape(bm):          # an even neckline edge; the front drapes like the jacket
        hull_drape(ctx, 0.003, lambda c: 0.95 < c.z < 1.40 and abs(c.x) < 0.15 and c.y < 0.0
                   and not armpit(c, 0.07))(bm)
        rim = [v for v in bm.verts if v.is_boundary and v.co.z > 1.42 and abs(v.co.x) < 0.12]
        for _ in range(4):
            bmesh.ops.smooth_vert(bm, verts=rim, factor=0.5, use_axis_x=True, use_axis_y=True, use_axis_z=True)
    shell(ctx, "SBP_Undershirt", us_pred, 0.0025, smooth=2, color="linen", solid=(0.002, True), shape=us_shape,
          protect=armpit, cuts=[
              ((0, 0, 0.955), (0, 0, 1), True, None),
              (NECK_CO + NECK_NO * 0.020, NECK_NO, False, NECK_REG),   # crew neck up inside the collar
          ])

    # ---------------- trousers, tucked into the boots
    def tr_pred(i, c):
        return 0.25 < c.z < 1.06 and wsum(ctx, i, ARM + HANDS) < 0.3
    def tr_shape(bm):
        """the seat bridges the cleft like taut fabric: across |x| < 0.04 the back surface is held on the
        line between the two buttock crowns at that height (a 2 mm dip for the seam)."""
        crowns = {}
        for v in bm.verts:
            c = v.co
            if c.y > 0.0 and 0.035 < abs(c.x) < 0.05 and 0.72 < c.z < 1.03:
                k = round(c.z / 0.006)
                crowns[k] = max(crowns.get(k, -1.0), c.y)
        for v in bm.verts:
            c = v.co
            if c.y > 0.0 and abs(c.x) < 0.04 and 0.72 < c.z < 1.03:
                k = round(c.z / 0.006)
                ys = [crowns[j] for j in (k - 1, k, k + 1) if j in crowns]
                if ys:
                    target = sum(ys) / len(ys) - 0.002 * (1 - abs(c.x) / 0.04)
                    if c.y < target:
                        c.y = target
        for _ in range(3):
            bmesh.ops.smooth_vert(bm, verts=[v for v in bm.verts if v.co.y > 0.0 and abs(v.co.x) < 0.05
                                             and 0.72 < v.co.z < 1.03 and not v.is_boundary],
                                  factor=0.4, use_axis_x=True, use_axis_y=True, use_axis_z=True)
    # waistband room (z > 0.92) for the tucked-in shirt; tucked into the boots below
    shell(ctx, "SBP_Trousers", tr_pred, lambda c: 0.0025 + 0.0045 * _sm(0.38, 0.45, c.z) + 0.004 * _sm(0.92, 0.98, c.z), smooth=8, color="trousers", solid=(0.003, True),
          extra_smooth=(lambda c: (abs(c.x) < 0.075 and 0.70 < c.z < 0.96) or (c.y > 0.0 and abs(c.x) < 0.07 and 0.70 < c.z < 1.04), 40),
          shape=tr_shape, cuts=[
        ((0, 0, 1.035), (0, 0, 1), False, None),
        ((0, 0, 0.32), (0, 0, 1), True, lambda c: abs(c.x) > 0.04),
    ])

    _tuck_shirt(ctx)                           # undershirt goes INSIDE the trousers (user 2026-11-27)

    # ---------------- boots: their own closed mesh (shaft hull + foot hull, fused, quads), open top
    _boots_v2(ctx)

    # ---------------- fingerless gloves (palm + proximal phalanges)
    def gl_pred(i, c):
        return wsum(ctx, i, ("hand", "thumb_proximal", "thumb_intermediate", "index_proximal",
                             "middle_proximal", "ring_proximal", "little_proximal")) > 0.55
    shell(ctx, "SBP_Gloves", gl_pred, 0.0025, smooth=1, color="leather", solid=(0.002, True), source="body")

    # ---------------- bracers: wrist to mid-forearm
    def br_pred(i, c):
        if wsum(ctx, i, ("lower_arm", "hand")) < 0.5:
            return False
        s = side(c)
        t = (c - wrist[s]).dot(-fdir[s])
        return -0.02 < t < 0.15
    shell(ctx, "SBP_Bracers", br_pred, 0.006, smooth=3, color="belt", solid=(0.004, False), source="body", cuts=[
        (wrist[1] - fdir[1] * 0.005, -fdir[1], True, lambda c: c.x > 0.2),
        (wrist[-1] - fdir[-1] * 0.005, -fdir[-1], True, lambda c: c.x < -0.2),
        (wrist[1] - fdir[1] * 0.125, -fdir[1], False, lambda c: c.x > 0.2),
        (wrist[-1] - fdir[-1] * 0.125, -fdir[-1], False, lambda c: c.x < -0.2),
    ])

    # ---------------- belt on the trousers, UNDER the jacket (user 2026-11-27)
    def be_pred(i, c):
        return 0.93 < c.z < 1.07 and wsum(ctx, i, TRUNK + LEGS) > 0.5 and wsum(ctx, i, ARM + HANDS) < 0.3
    shell(ctx, "SBP_Belt", be_pred, 0.008, smooth=4, color="belt", solid=(0.004, False),
          shape=wrap_over(ctx, ["SBP_Trousers", "SBP_Undershirt"], 0.0025), cuts=[
        ((0, 0, 0.965), (0, 0, 1), True, None), ((0, 0, 1.005), (0, 0, 1), False, None)])

    # scarf removed (user 2026-11-27); _scarf() kept for later
    drop("SBP_Scarf")

    # ---------------- jacket: open front, stand collar, sleeves pushed to just below the elbow
    # open front: each lapel edge is a plane through (0.026, 1.47) and (0.085, 0.885) (x, z), front only
    lap = V((0.085 - 0.026, 0, 0.885 - 1.47)).normalized()
    LAPELS = [(V((0.026 * sx, 0, 1.47)), V((-lap.z * sx, 0, lap.x)), True,
               (lambda c, sx=sx: c.y < -0.035 and c.z < 1.50 and c.x * sx > -0.0005 and abs(c.x) < 0.16))
              for sx in (1, -1)]

    def jk_pred(i, c):
        if c.z < 0.86 or c.z > 1.56 or wsum(ctx, i, ("head",)) > 0.5 or wsum(ctx, i, HANDS) > 0.5:
            return False
        if abs(c.x) > 0.17:
            s = side(c)
            return (c - elbow[s]).dot(fdir[s]) < 0.12     # past the cut: the plane at 0.08 makes the edge
        return True

    def jk_gap(c):
        g = 0.011 + 0.006 * _sm(1.15, 0.95, c.z)          # looser toward the hem
        if abs(c.x) > 0.19:
            g += 0.003                                     # sleeves: a little more room over the arm
        return 0.007 if armpit(c, 0.05) else g

    def opening(c):        # half-width of the open front at height z
        return 0.028 + 0.06 * _sm(1.42, 0.96, c.z)

    def jk_shape(bm):
        # bunched sleeve ends and a slightly flared hem
        for s in (1, -1):
            cut = elbow[s] + fdir[s] * 0.08
            push_near(bm, lambda c, s=s, cut=cut: (abs((c - cut).dot(fdir[s])) / 0.03
                                                  if (c.x * s) > 0.2 else None), 0.004)
        push_near(bm, lambda c: (c.z - 0.915) / 0.06 if c.z < 0.975 else None, 0.006)
        hull_drape(ctx, jk_gap, lambda c: 0.90 < c.z < 1.40 and abs(c.x) < 0.17 and not armpit(c, 0.07))(bm)
        # (keep_outside over the shirt/trousers/belt runs as the jacket's post step, after the untangle)
        wrap_over(ctx, ["SBP_Belt", "SBP_Trousers", "SBP_Undershirt"], 0.003,      # over the belt - the waist
                  zone=lambda c: c.z < 1.07 and abs(c.x) < 0.2)(bm)               # band only, never the sleeves

    jacket = shell(ctx, "SBP_Jacket", jk_pred, jk_gap, smooth=12, color="jacket", solid=(0.004, False),
                   post=keep_outside(["SBP_Undershirt", "SBP_Trousers", "SBP_Belt"], 0.004),
                   protect=armpit,
                   extra_smooth=(lambda c: c.y < -0.02 and 1.0 < c.z < 1.40 and abs(c.x) < 0.17, 30),
                   shape=jk_shape, cuts=[
                       ((0, 0, 0.915), (0, 0, 1), True, None),     # hip length: hangs over the belt
                       (NECK_CO, NECK_NO, False, NECK_REG),
                       (elbow[1] + fdir[1] * 0.08, fdir[1], False, lambda c: c.x > 0.2),
                       (elbow[-1] + fdir[-1] * 0.08, fdir[-1], False, lambda c: c.x < -0.2),
                   ] + LAPELS)

    # pattern remesh (sewn-garment topology): body panel + two sleeves, each retopologized on its own,
    # re-cut on clean planes, sleeves stitched back on at the armhole loop; shape + weights kept
    remesh_jacket(ctx, LAPELS, NECK_CO, NECK_NO, elbow, fdir)
    _collar(ctx, NECK_CO, NECK_NO)
    jacket_unwrap(bpy.data.objects["SBP_Jacket"], ctx.rig)  # after the collar rows exist
    # the shirt under the jacket deforms exactly like the jacket (it can never poke through)
    weights_from(bpy.data.objects["SBP_Undershirt"], bpy.data.objects["SBP_Jacket"], maxdist=0.05)
    # ...except the tucked-in part, which rides the trousers' waistband (legs swing -> it never pokes out)
    weights_from(bpy.data.objects["SBP_Undershirt"], bpy.data.objects["SBP_Trousers"], maxdist=0.03,
                 zone=lambda c: c.z < TUCK_Z)
    # a jacket hangs from the torso: no leg weights (they pinched the hem when the legs move)
    for n in ("SBP_Undershirt", "SBP_Belt"):              # (the jacket's are moved before its unskin)
        move_weights(bpy.data.objects[n], ("upper_leg_l", "upper_leg_r"), "hips")

    # ---------------- hair (hair slot): tight base layer + locks grown along the scalp
    def hr_pred(i, c):
        return wsum(ctx, i, ("head",)) > 0.6 and c.z > hairline(c)
    shell(ctx, "SBP_HairBase", hr_pred, 0.0015, smooth=1, color="hair", source="body")
    _hair_locks(ctx)

    # scarf tails ("necktie") removed (user 2026-11-27); _scarf_tails() kept for later
    _drop_scarf_tails(rig)
    # satchel + strap removed (user 2026-11-27)
    for n in ("SBP_Satchel", "SBP_SatchelStrap_front", "SBP_SatchelStrap_back"):
        drop(n)
    settle_rest()                                  # A (rest) pose: no garment inside the one beneath it
    _mask_covered_skin(ctx, ["SBP_Undershirt", "SBP_Jacket", "SBP_Trousers"],
                       extra=lambda c: c.z < BOOT_TOP - 0.012)   # everything inside the boots
    optimize_head()
    for pb in rig.pose.bones:
        pb.matrix_basis = saved.get(pb.name, Matrix.Identity(4))
    bpy.context.view_layer.update()


def hairline(c):
    """hairline height: 1.705 over the forehead, 1.655 at the temples, down to the nape behind the ears."""
    h = 1.705 - 0.05 * _sm(-0.075, -0.02, c.y) - 0.105 * _sm(-0.005, 0.045, c.y)
    # above the ear the hair grows down to just over the ear (no bare temple band)
    band = max(0.0, 1 - abs(c.y + 0.035) / 0.045) * _sm(0.05, 0.072, abs(c.x))
    return min(h, max(1.645, h - 0.04 * band)) if band > 0 else h


CROWN = V((0.0, 0.045, 1.742))


HAIR_LAYERS = (   # spacing, width, extra lift, length factor, seed  (tousled side part, 2026-11-27)
    (0.0095, 0.0095, 0.0, 0.95, 7),
    (0.0190, 0.0150, 0.0042, 1.05, 11),
)
PART_X = 0.032    # the side part, on the character's left (+x), front hairline back to the crown


def _hair_locks(ctx, base_tris=3500):
    """under layer fused into one solid hair volume (no gaps to the scalp, grooves where locks meet);
    top layer kept as crisp individual clumped locks (the visible detail)."""
    drop("SBP_HairLocks")
    total = 0
    bms = []
    for spacing, width, lift, lfac, seed in HAIR_LAYERS:
        b_ = bmesh.new()
        total += _hair_layer_part(ctx, b_, spacing, width, lift, lfac, seed)
        bmesh.ops.recalc_face_normals(b_, faces=b_.faces[:])
        bms.append(b_)
    m2 = bpy.data.meshes.new("SBP_HairLocks")
    bms[0].to_mesh(m2)
    o = bpy.data.objects.new("SBP_HairLocks", m2)
    coll().objects.link(o)
    one = dict(object=o, active_object=o, selected_objects=[o], selected_editable_objects=[o])
    o.data.remesh_voxel_size = 0.0017
    with bpy.context.temp_override(**one):
        bpy.ops.object.voxel_remesh()
    bm = bmesh.new()
    bm.from_mesh(o.data)
    seen = set()
    for v in bm.verts:                         # drop crumbs
        if v in seen:
            continue
        st, comp = [v], []
        seen.add(v)
        while st:
            x = st.pop()
            comp.append(x)
            for e in x.link_edges:
                y = e.other_vert(x)
                if y not in seen:
                    seen.add(y)
                    st.append(y)
        if len(comp) < 60:
            bmesh.ops.delete(bm, geom=comp, context='VERTS')
    bm.to_mesh(o.data)
    bm.free()
    sm = o.modifiers.new("S", 'CORRECTIVE_SMOOTH')
    sm.factor, sm.iterations, sm.use_only_smooth = 0.5, 14, True
    dm = o.modifiers.new("D", 'DECIMATE')
    dm.ratio = min(1.0, base_tris / max(sum(len(p.vertices) - 2 for p in o.data.polygons), 1))
    with bpy.context.temp_override(**one):
        bpy.ops.object.modifier_apply(modifier="S")
        bpy.ops.object.modifier_apply(modifier="D")
    # + the crisp top-layer locks
    tmp = bpy.data.meshes.new("_hair_detail")
    for b_ in bms[1:]:
        b_.to_mesh(tmp)
        bm = bmesh.new()
        bm.from_mesh(o.data)
        bm.from_mesh(tmp)
        bm.to_mesh(o.data)
        bm.free()
    bpy.data.meshes.remove(tmp)
    for b_ in bms:
        b_.free()
    for p in o.data.polygons:
        p.use_smooth = True
    o.data.materials.append(mat("hair"))
    _bind_rigid(o, ctx.rig, "head")
    return o, total


EAR = (0.090, -0.031, 1.607)          # ear centre (|x|), CC0 head as scaled
EAR_R = (0.022, 0.024, 0.034)         # ear shield radii (x, y, z): the ear itself, top ~1.641


def _in_ear(c, grow=0.0):
    ex, ey, ez = EAR
    rx, ry, rz = EAR_R
    if abs(c.x) < 0.074:
        return False
    return (((abs(c.x) - ex) / (rx + grow)) ** 2 + ((c.y - ey) / (ry + grow)) ** 2 +
            ((c.z - ez) / (rz + grow)) ** 2) < 1.0


def _ear_clear(p, off):
    """push a hair point out of the ear shield (ellipsoid round the ear + off): hair arcs over the ear."""
    ex, ey, ez = EAR
    rx, ry, rz = EAR_R[0] + off, EAR_R[1] + off, EAR_R[2] + off
    sx = 1.0 if p.x >= 0 else -1.0
    d = V(((abs(p.x) - ex) / rx, (p.y - ey) / ry, (p.z - ez) / rz))
    if d.length >= 1.0 or abs(p.x) < 0.06:
        return p
    if d.length < 1e-6:
        d = V((1, 0, 0))
    d.normalize()
    return V(((ex + d.x * rx) * sx, ey + d.y * ry, ez + d.z * rz))


def _hair_layer_part(ctx, out, spacing, width, lift, lfac, seed):
    """Tousled side part (user 2026-11-27, medieval traveler): clumps with an arched (cupped) cross-section
    rooted on the scalp and marched along it (projected onto an offset surface, so they rest ON the head).
    Flow: the big side sweeps across the forehead to the right temple, the small side falls to the left
    ear, the back flows down from the crown whorl; hair lifts off the part line for volume. Tousle = per-
    clump direction jitter, twist, length spread and outward tip flicks."""
    import random
    rnd = random.Random(seed)
    me = ctx.body.data
    head = [v for v in me.vertices if ctx.w[v.index].get("head", 0) > 0.6 and not _in_ear(v.co, 0.004)]
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.verts.ensure_lookup_table()
    hv = {v.index for v in head}
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if v.index not in hv], context='VERTS')
    scalp = BVHTree.FromBMesh(bm)
    bm.free()

    def onscalp(p, off):
        q, n, _, _ = scalp.find_nearest(p)
        return _ear_clear(q + n * off, off), n

    def ss(e0, e1, x):
        t = min(1.0, max(0.0, (x - e0) / (e1 - e0)))
        return t * t * (3 - 2 * t)

    def flow(r):
        """initial direction (world) and kind for a root."""
        behind = ss(0.0, 0.055, r.y)                     # 0 in front of the crown, 1 behind
        fringe = ss(-0.025, -0.075, r.y)                 # 1 at the front hairline
        near_part = max(0.0, 1 - abs(r.x - PART_X) / 0.035)
        if r.x < PART_X:                                 # big side: across to the character's right,
            fr = V((-0.7, -1.0, 0.0)).lerp(V((-1.0, -0.55, 0.0)), near_part)   # diagonally from the part
            d = V((-1.0, 0.12, -0.25)).lerp(fr, fringe)
        else:                                            # small side: down-forward toward the left temple
            d = V((1.0, 0.08, -0.35)).lerp(V((0.3, -1.0, -0.2)), fringe)
        if fringe < 0.5:                                 # above the ear: swept back toward the nape
            d = d.normalized() + V((0, 0.45 * max(0.0, 1 - abs(r.y - EAR[1]) / 0.06), -0.1))
        back = (r - CROWN)
        back.z = min(back.z, 0.0) - 0.02
        d = d.normalized().lerp(back.normalized(), behind)
        kind = "back" if behind > 0.5 else ("fringe" if fringe > 0.5 else "side")
        return d.normalized(), kind

    cand = [v.co.copy() for v in head if v.co.z > hairline(v.co) + 0.006]

    def thin_out(pts_, sp):
        out_ = []
        for c in pts_:
            if c.y < 0.03 and abs(c.x - PART_X) < 0.0045:   # keep the part line itself clear
                continue
            if all((c - r).length > sp for r in out_):
                out_.append(c)
        return out_
    rnd.shuffle(cand)
    roots = thin_out(cand, spacing)
    down = V((0, 0, -1))
    SIDES, SEGS = 5, 6

    # ---- guide locks (clump centres): the flow, length, jitter, twist and flick live here
    guides = []
    for r in thin_out(cand, 0.024):
        d0, kind = flow(r)
        big = r.x < PART_X
        L = {"fringe": 0.09 if big else 0.07, "side": 0.085, "back": 0.10}[kind]
        L *= (0.82 + 0.38 * rnd.random()) * lfac
        part_lift = 0.0065 * max(0.0, 1 - abs(r.x - PART_X) / 0.03) * (1 - ss(0.02, 0.05, r.y))
        p, n = onscalp(r, 0.003 + lift * 0.5)
        jit = math.radians(rnd.gauss(0, 8))
        d = (d0 - n * d0.dot(n)).normalized()
        d = (d * math.cos(jit) + n.cross(d) * math.sin(jit)).normalized()
        grav = {"fringe": 0.30, "side": 0.55, "back": 0.6}[kind]
        flick = rnd.random() * 0.006 if rnd.random() < 0.4 else 0.0
        gp, go = [p], [0.003 + lift * 0.5]
        step = L / SEGS
        for k in range(SEGS):
            t = (k + 1) / SEGS
            d = (d + down * grav * step * 9).normalized()
            off = 0.0035 + lift + 0.008 * t + part_lift * math.sin(math.pi * min(1.0, t * 1.4)) \
                + (flick * ((t - 0.65) / 0.35) ** 2 if t > 0.65 else 0.0)
            q, n = onscalp(gp[-1] + d * step, off)
            zmin = 1.658 + 0.3 * min(0.09, max(0.0, q.x + 0.06))   # diagonal side-swept fringe edge:
            if q.y < -0.04 and q.x > -0.075 and q.z < zmin:         # high at the part, low at the right temple
                q.z = zmin
            if q.z < 1.535:                                        # nape
                q.z = 1.535
            dd = q - gp[-1]
            d = (dd - n * dd.dot(n)).normalized() if dd.length > 1e-6 else d
            gp.append(q)
            go.append(off)
        guides.append((r, big, gp, go, math.radians(rnd.uniform(-18, 18))))

    # ---- strands: follow the nearest guide (same side of the part), converging on its tip = a clump
    for r in roots:
        big = r.x < PART_X
        pool = [g for g in guides if g[1] == big or r.y > 0.03] or guides
        g = min(pool, key=lambda g_: (g_[0] - r).length)
        rel = r - g[0]
        crown_w = 1.0 + 0.6 * max(0.0, 1 - (r - CROWN).length / 0.04)   # cover the whorl
        twist = g[4] + math.radians(rnd.uniform(-6, 6))
        shrink = 0.9 + 0.1 * rnd.random()
        pts, nrms = [], []
        for k in range(SEGS + 1):
            t = k / SEGS
            c = 1.0 - 0.88 * t ** 1.2
            base = g[2][0].lerp(g[2][k], shrink) if k else g[2][0]
            q, n = onscalp(base + rel * c, g[3][k] + rnd.random() * 0.0008 * t)
            pts.append(q)
            nrms.append(n)
        rings = []
        for k, (q, n) in enumerate(zip(pts, nrms)):
            t = k / SEGS
            tan = (pts[min(k + 1, SEGS)] - pts[max(k - 1, 0)]).normalized()
            wide = n.cross(tan).normalized()
            thin = tan.cross(wide).normalized()
            a_ = twist * t                                  # the lock turns a little along its length
            wide, thin = wide * math.cos(a_) + thin * math.sin(a_), thin * math.cos(a_) - wide * math.sin(a_)
            w = crown_w * width * (0.8 + 0.2 * min(1.0, t / 0.2)) * (1 - 0.62 * t ** 1.3) + 0.0012
            h = 0.0036 * (1 - 0.55 * t)            # flat-ish tips (no thin drips)
            cup = 0.35 * w
            ring = []
            for j in range(SIDES):
                a = 2 * math.pi * j / SIDES
                ca, sa = math.cos(a), math.sin(a)
                ring.append(out.verts.new(q + wide * ca * w + thin * (sa * h - cup * ca * ca)))
            rings.append(ring)
        for a, b in zip(rings, rings[1:]):
            for j in range(SIDES):
                out.faces.new((a[j], a[(j + 1) % SIDES], b[(j + 1) % SIDES], b[j]))
        out.faces.new(list(reversed(rings[0])))
        tip = out.verts.new(pts[-1] + (pts[-1] - pts[-2]).normalized() * 0.0025)
        for j in range(SIDES):
            out.faces.new((rings[-1][j], rings[-1][(j + 1) % SIDES], tip))
    return len(roots)


def _hair_layer(ctx, out, spacing, width, lift, lfac, seed):
    """Tapered, flattened locks rooted on the scalp. Each lock marches along the scalp (projected onto an
    offset surface, so it rests ON the head), flowing away from the crown whorl with a pull of gravity;
    fringe locks sweep forward over the forehead and stop above the brows, side locks cover the ear tops,
    back locks reach the nape. Tips lift a little for volume."""
    import random
    rnd = random.Random(seed)
    me = ctx.body.data
    head = [v for v in me.vertices if ctx.w[v.index].get("head", 0) > 0.6]
    # scalp BVH (head only) for projection
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.verts.ensure_lookup_table()
    hv = {v.index for v in head}
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if v.index not in hv], context='VERTS')
    scalp = BVHTree.FromBMesh(bm)
    bm.free()

    def onscalp(p, off):
        q, n, _, _ = scalp.find_nearest(p)
        return q + n * off, n

    # roots: scalp verts above the hairline (a little inside it), thinned to `spacing`
    cand = [v.co.copy() for v in head if v.co.z > hairline(v.co) + 0.006]
    rnd.shuffle(cand)
    roots = []
    for c in cand:
        if all((c - r).length > spacing for r in roots):
            roots.append(c)
    down = V((0, 0, -1))
    SIDES, SEGS = 4, 6
    for r in roots:
        front = r.y < -0.035
        side = abs(r.x) > 0.045 and not front
        L = (0.075 if front else 0.085 if side else 0.10) * (0.85 + 0.35 * rnd.random()) * lfac
        p, n = onscalp(r, 0.003 + lift * 0.5)
        away = r - CROWN
        if front:   # fringe: forward, swept to one side (part on the character's left)
            away = V((-0.6 if r.x > 0.012 else -0.25, -1.0, 0.0))
        d = (away - n * away.dot(n)).normalized()
        pts, nrms = [p], [n]
        step = L / SEGS
        for k in range(SEGS):
            t = (k + 1) / SEGS
            g = down * (0.55 if not front else 0.35)
            d = (d + g * step * 9).normalized()
            off = 0.0035 + lift + 0.008 * t + rnd.random() * 0.002 * t
            q = pts[-1] + d * step
            q, n = onscalp(q, off)
            if front and q.z < 1.668:          # fringe stops above the brows
                q.z = 1.668
            if q.z < 1.535:                    # nape
                q.z = 1.535
            d = (q - pts[-1])
            d = (d - n * d.dot(n)).normalized() if d.length > 1e-6 else d
            pts.append(q)
            nrms.append(n)
        # loft a flattened, tapering cross-section; wide axis lies along the scalp
        rings = []
        for k, (q, n) in enumerate(zip(pts, nrms)):
            t = k / SEGS
            tan = (pts[min(k + 1, SEGS)] - pts[max(k - 1, 0)]).normalized()
            wide = n.cross(tan).normalized()
            thin = tan.cross(wide).normalized()
            w = width * (1 - t) ** 0.45 + 0.0015
            h = 0.0032 * (1 - t) + 0.0009
            ring = []
            for j in range(SIDES):
                a = 2 * math.pi * j / SIDES
                ring.append(out.verts.new(q + wide * math.cos(a) * w + thin * math.sin(a) * h))
            rings.append(ring)
        for a, b in zip(rings, rings[1:]):
            for j in range(SIDES):
                out.faces.new((a[j], a[(j + 1) % SIDES], b[(j + 1) % SIDES], b[j]))
        out.faces.new(list(reversed(rings[0])))
        tip = out.verts.new(pts[-1] + (pts[-1] - pts[-2]).normalized() * 0.006)
        for j in range(SIDES):
            out.faces.new((rings[-1][j], rings[-1][(j + 1) % SIDES], tip))
    return len(roots)


BOOT_TOP = 0.37


def _hull_obj(pts):
    bm = bmesh.new()
    for q in pts:
        bm.verts.new(q)
    bmesh.ops.convex_hull(bm, input=bm.verts[:])
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context='VERTS')
    return bm


def _boots(ctx, gap_shaft=0.0085, gap_foot=0.008, faces=750):
    """Left boot = union(convex hull of the shin slab, convex hull of the foot) fused by voxel remesh,
    relaxed, QuadriFlow quads, top cap removed, turned cuff; right boot = mirror. Weights from the body."""
    for n in ("SBP_Boots", "SBP_Boot_tmp"):
        drop(n)
    me = ctx.body.data
    shaft = [v.co + v.normal * gap_shaft for v in me.vertices if 0.07 < v.co.z < BOOT_TOP + 0.004 and v.co.x > 0.03]
    foot = []
    for v in me.vertices:
        if v.co.z < 0.135 and v.co.x > 0.03:
            q = v.co + v.normal * gap_foot
            q.z = max(q.z, 0.0)
            foot.append(q)
    bm = _hull_obj(shaft)
    bm2 = _hull_obj(foot)
    m1 = bpy.data.meshes.new("SBP_Boot_tmp")
    bm.to_mesh(m1)
    bm.free()
    m2 = bpy.data.meshes.new("tmp_foot")
    bm2.to_mesh(m2)
    bm2.free()
    o = bpy.data.objects.new("SBP_Boot_tmp", m1)
    coll().objects.link(o)
    o2 = bpy.data.objects.new("tmp_foot", m2)
    coll().objects.link(o2)
    ctxo = dict(object=o, active_object=o, selected_objects=[o, o2], selected_editable_objects=[o, o2])
    with bpy.context.temp_override(**ctxo):
        bpy.ops.object.join()
    o.data.remesh_voxel_size = 0.0025
    with bpy.context.temp_override(object=o, active_object=o, selected_objects=[o], selected_editable_objects=[o]):
        bpy.ops.object.voxel_remesh()
    sm = o.modifiers.new("S", 'CORRECTIVE_SMOOTH')
    sm.factor, sm.iterations, sm.use_only_smooth = 0.5, 8, True
    with bpy.context.temp_override(object=o, active_object=o, selected_objects=[o], selected_editable_objects=[o]):
        bpy.ops.object.modifier_apply(modifier="S")
        r = bpy.ops.object.quadriflow_remesh(target_faces=faces, use_preserve_sharp=False, smooth_normals=True,
                                             seed=3)
    if 'FINISHED' not in r:
        raise RuntimeError("QuadriFlow failed on the boot")
    bm = bmesh.new()
    bm.from_mesh(o.data)
    # open the top, flatten the sole, turned cuff
    bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=V((0, 0, BOOT_TOP)),
                           plane_no=V((0, 0, 1)), clear_outer=True)
    for v in bm.verts:
        if v.co.z < 0.008:
            v.co.z = 0.0
    # sole outline: relax the ring of verts just above the ground so the edge is even
    for _ in range(4):
        bmesh.ops.smooth_vert(bm, verts=[v for v in bm.verts if 0.0 < v.co.z < 0.02], factor=0.5,
                              use_axis_x=True, use_axis_y=True, use_axis_z=False)
    # top rim: boundary exactly on the plane, then an even turned cuff (radial from the shaft centre)
    rim = [v for v in bm.verts if v.is_boundary]
    cen = sum((v.co for v in rim), V()) / max(len(rim), 1)
    for _ in range(3):
        bmesh.ops.smooth_vert(bm, verts=rim, factor=0.5, use_axis_x=True, use_axis_y=True, use_axis_z=False)
    for v in bm.verts:
        d = (BOOT_TOP - v.co.z) / 0.045
        if d < 1.0:
            rad = V((v.co.x - cen.x, v.co.y - cen.y, 0)).normalized()
            v.co += rad * 0.006 * (1 - d) ** 1.5
    # mirror -> right boot
    right = [v.co.copy() for v in bm.verts]
    vmap = {}
    for v in list(bm.verts):
        vmap[v] = bm.verts.new(V((-v.co.x, v.co.y, v.co.z)))
    for f in list(bm.faces):
        bm.faces.new([vmap[v] for v in reversed(f.verts)])
    bm.to_mesh(o.data)
    bm.free()
    o.name = o.data.name = "SBP_Boots"
    for p in o.data.polygons:
        p.use_smooth = True
    o.data.materials.clear()
    o.data.materials.append(mat("boots"))
    s = o.modifiers.new("Solidify", 'SOLIDIFY')
    s.thickness, s.offset, s.use_rim_only = 0.004, 1.0, True
    o.parent = ctx.rig
    transfer_weights(ctx, o)
    a = o.modifiers.new("Armature", 'ARMATURE')
    a.object = ctx.rig
    return o


SOLE_T = 0.010          # leather sole thickness
HEEL_H = 0.016          # stacked heel block height (the sole rests on it at the back)


def _sole_top(y, y_back, y_ball):
    """height of the sole's top surface (= the upper's bottom): heel raised, arch sloping, toe spring."""
    y_hf = y_back - 0.072                     # breast of the heel
    if y >= y_hf:
        return HEEL_H + SOLE_T
    if y <= y_ball:
        h = SOLE_T
        if y < y_ball - 0.04:
            h += 0.006 * min(1.0, ((y_ball - 0.04) - y) / 0.05) ** 2
        return h
    t = (y - y_ball) / (y_hf - y_ball)
    t = t * t * (3 - 2 * t)
    return SOLE_T + HEEL_H * t


def _box(bm, c, ax, half, mi):
    """box at c with axes ax (3 unit vectors) and half extents; faces get material index mi."""
    vs = []
    for sx_ in (-1, 1):
        for sy_ in (-1, 1):
            for sz_ in (-1, 1):
                vs.append(bm.verts.new(c + ax[0] * half[0] * sx_ + ax[1] * half[1] * sy_ + ax[2] * half[2] * sz_))
    for q in ((0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3)):
        f = bm.faces.new([vs[i] for i in q])
        f.material_index = mi


def _ring_faces(bm, a, b, mi, closed=True):
    n = len(a)
    for i in range(n if closed else n - 1):
        j = (i + 1) % n
        f = bm.faces.new((a[i], a[j], b[j], b[i]))
        f.material_index = mi


def _resample_loop(pts, n):
    """closed polyline -> n points evenly spaced by arc length."""
    L = [0.0]
    for i in range(len(pts)):
        L.append(L[-1] + (pts[(i + 1) % len(pts)] - pts[i]).length)
    tot = L[-1]
    out, k = [], 0
    for i in range(n):
        d = tot * i / n
        while L[k + 1] < d:
            k += 1
        t = (d - L[k]) / max(L[k + 1] - L[k], 1e-9)
        out.append(pts[k].lerp(pts[(k + 1) % len(pts)], t))
    return out


def _boots_v2(ctx, gap_shaft=0.0085, gap_foot=0.008, faces=480):
    """Medieval travel boots (user 2026-11-27): leather upper (shaft hull + foot hull fused, quads, roomy
    rounded toe) on a stitched welt sole with toe spring and a stacked heel, a turnover cuff with a wavy
    hem, and an ankle strap with an iron buckle on the outer side. Left boot built, right = mirror."""
    for n in ("SBP_Boots", "SBP_Boot_tmp", "tmp_foot"):
        drop(n)
    me = ctx.body.data
    # the hull runs 3 cm past the top, so the cut goes through the walls (not the hull's sloped cap)
    shaft = [v.co + v.normal * gap_shaft for v in me.vertices if 0.07 < v.co.z < BOOT_TOP + 0.03 and v.co.x > 0.03]
    foot = []
    for v in me.vertices:
        if v.co.z < 0.135 and v.co.x > 0.03:
            q = v.co + v.normal * gap_foot
            q.z = max(q.z, 0.0)
            if q.y < -0.07:                    # toe room: a rounded toe a little past the foot
                q.y -= 0.010 * min(1.0, (-0.07 - q.y) / 0.06)
            foot.append(q)
    y_back = max(q.y for q in foot)
    y_ball = -0.06
    o = None
    parts = []
    for pts, nm in ((shaft, "SBP_Boot_tmp"), (foot, "tmp_foot")):
        bm = _hull_obj(pts)
        m = bpy.data.meshes.new(nm)
        bm.to_mesh(m)
        bm.free()
        ob = bpy.data.objects.new(nm, m)
        coll().objects.link(ob)
        parts.append(ob)
    o = parts[0]
    ctxo = dict(object=o, active_object=o, selected_objects=parts, selected_editable_objects=parts)
    with bpy.context.temp_override(**ctxo):
        bpy.ops.object.join()
    one = dict(object=o, active_object=o, selected_objects=[o], selected_editable_objects=[o])
    o.data.remesh_voxel_size = 0.0025
    with bpy.context.temp_override(**one):
        bpy.ops.object.voxel_remesh()
    sm = o.modifiers.new("S", 'CORRECTIVE_SMOOTH')
    sm.factor, sm.iterations, sm.use_only_smooth = 0.5, 8, True
    with bpy.context.temp_override(**one):
        bpy.ops.object.modifier_apply(modifier="S")
        r = bpy.ops.object.quadriflow_remesh(target_faces=faces, use_preserve_sharp=False, smooth_normals=True,
                                             seed=3)
    if 'FINISHED' not in r:
        raise RuntimeError("QuadriFlow failed on the boot")
    bm = bmesh.new()
    bm.from_mesh(o.data)
    # ---- upper: open top on the plane, even rim
    bmesh.ops.bisect_plane(bm, geom=bm.verts[:] + bm.edges[:] + bm.faces[:], plane_co=V((0, 0, BOOT_TOP)),
                           plane_no=V((0, 0, 1)), clear_outer=True)
    bmesh.ops.remove_doubles(bm, verts=bm.verts[:], dist=0.0015)
    rim = [v for v in bm.verts if v.is_boundary]
    for v in rim:
        v.co.z = BOOT_TOP
    for _ in range(4):
        new = {}
        for v in rim:
            nb = [e.other_vert(v).co for e in v.link_edges if e.is_boundary]
            if len(nb) == 2:
                new[v] = v.co.lerp((nb[0] + nb[1]) / 2, 0.5)
        for v, c in new.items():
            v.co = c
    # ---- trousers tuck in: the shaft clears them by 3 mm where they are inside (top 7 cm, faded)
    surf = _surface_bvh(["SBP_Trousers"])
    for _ in range(2):
        for v in bm.verts:
            if v.co.z < 0.30:
                continue
            q, n, _, d = surf.find_nearest(v.co)
            if q is None or d > 0.04:
                continue
            need = 0.003 * min(1.0, (v.co.z - 0.30) / 0.02)
            have = (v.co - q).dot(n)
            if have < need:
                v.co += n * (need - have)
    for _ in range(2):
        bmesh.ops.smooth_vert(bm, verts=[v for v in bm.verts if v.co.z > 0.28 and not v.is_boundary],
                              factor=0.4, use_axis_x=True, use_axis_y=True, use_axis_z=False)
    for v in bm.verts:                         # the push has a z part: rim back onto its plane
        if v.is_boundary:
            v.co.z = BOOT_TOP
    # ---- bottom of the upper onto the sole's top (heel raised, arch sloping, toe spring)
    for v in bm.verts:
        if v.co.z < 0.008:
            v.co.z = 0.0
    for v in bm.verts:
        if v.co.z < 0.05:
            h = _sole_top(v.co.y, y_back, y_ball)
            v.co.z = h + v.co.z * (0.05 - h) / 0.05
    for f in bm.faces:
        f.material_index = 0
    up_tree = BVHTree.FromBMesh(bm)
    # ---- welt sole: outline of the upper's base, sampled evenly
    base = [v.co for v in bm.verts if v.co.z < _sole_top(v.co.y, y_back, y_ball) + 0.006]
    cx = sum(c.x for c in base) / len(base)
    cy = sum(c.y for c in base) / len(base)
    # footprint = 2D convex hull of the base (monotone chain), counter-clockwise
    pts2 = sorted({(round(c.x, 5), round(c.y, 5)) for c in base})
    def _half(seq):
        h = []
        for q in seq:
            while len(h) >= 2 and ((h[-1][0] - h[-2][0]) * (q[1] - h[-2][1]) -
                                   (h[-1][1] - h[-2][1]) * (q[0] - h[-2][0])) <= 0:
                h.pop()
            h.append(q)
        return h
    lo, hi = _half(pts2), _half(reversed(pts2))
    outline = [V((x, y, 0)) for x, y in lo[:-1] + hi[:-1]]
    outline = _resample_loop(outline, 120)
    for _ in range(6):                          # round the hull's straight runs into a shoe outline
        outline = [outline[i - 1] * 0.25 + outline[i] * 0.5 + outline[(i + 1) % 120] * 0.25 for i in range(120)]
    outline = _resample_loop(outline, 60)
    nrm2 = []
    for i, p in enumerate(outline):
        t = outline[(i + 1) % 60] - outline[i - 1]
        nrm2.append(V((t.y, -t.x, 0)).normalized())   # loop runs counter-clockwise -> right = outward
    rings = []
    for (out, dz) in ((-0.004, 0.0015), (0.0045, 0.0015), (0.0056, -0.003), (0.005, -SOLE_T + 0.002),
                      (0.0035, -SOLE_T)):
        ring = []
        for p, n2 in zip(outline, nrm2):
            ht = _sole_top(p.y, y_back, y_ball)
            ring.append(bm.verts.new(V((p.x + n2.x * out, p.y + n2.y * out, ht + dz))))
        rings.append(ring)
    for a_, b_ in zip(rings, rings[1:]):
        _ring_faces(bm, a_, b_, 1)
    for ring, flip in ((rings[0], True), (rings[-1], False)):
        f = bm.faces.new(list(reversed(ring)) if flip else ring)
        f.material_index = 1
        tri = bmesh.ops.triangulate(bm, faces=[f], quad_method='BEAUTY', ngon_method='BEAUTY')["faces"]
        for t in tri:
            t.material_index = 1
    # ---- stacked heel under the back of the sole
    y_hf = y_back - 0.072
    hp = [V((p.x + n2.x * 0.003, p.y + n2.y * 0.003, 0)) for p, n2 in zip(outline, nrm2)]
    back = [i for i, p in enumerate(hp) if p.y > y_hf]
    # contiguous run (the loop may wrap)
    start = next(i for i in back if (i - 1) % 60 not in back)
    run = []
    i = start
    while i in back:
        run.append(hp[i])
        i = (i + 1) % 60
    a0, a1 = hp[(start - 1) % 60], hp[start]
    b0, b1 = hp[(i - 1) % 60], hp[i % 60]
    def cross_y(p, q):
        t = (y_hf - p.y) / ((q.y - p.y) or 1e-9)
        return p.lerp(q, t)
    poly = [cross_y(a0, a1)] + run + [cross_y(b0, b1)]
    e0, e1 = poly[-1], poly[0]
    poly += [e0.lerp(e1, k / 4) for k in (1, 2, 3)]     # the heel's breast
    hc = sum(poly, V()) / len(poly)
    top = [bm.verts.new(V((p.x, p.y, HEEL_H + 0.0005))) for p in poly]
    bot = [bm.verts.new(hc.lerp(V((p.x, p.y, 0)), 0.96) + V((0, 0, 0))) for p in poly]
    for v in bot:
        v.co.z = 0.0
    _ring_faces(bm, top, bot, 1)
    for ring, flip in ((top, True), (bot, False)):
        f = bm.faces.new(list(reversed(ring)) if flip else ring)
        f.material_index = 1
        for t in bmesh.ops.triangulate(bm, faces=[f], quad_method='BEAUTY', ngon_method='BEAUTY')["faces"]:
            t.material_index = 1
    # ---- turnover cuff: folds out of the rim and hangs over the shaft, wavy hem, a lip of thickness
    rset = {v for v in bm.verts if v.is_boundary and abs(v.co.z - BOOT_TOP) < 1e-5}
    rc = sum((v.co for v in rset), V()) / len(rset)
    rim = [next(iter(rset))]                   # walk the boundary (an angle sort folds concave spots)
    while True:
        nxt = [e.other_vert(rim[-1]) for e in rim[-1].link_edges
               if e.is_boundary and e.other_vert(rim[-1]) in rset]
        nxt = [w for w in nxt if len(rim) < 2 or w is not rim[-2]]
        if not nxt or nxt[0] is rim[0]:
            break
        rim.append(nxt[0])
    area = sum((rim[i - 1].co.x - rc.x) * (rim[i].co.y - rc.y) - (rim[i].co.x - rc.x) * (rim[i - 1].co.y - rc.y)
               for i in range(len(rim)))
    if area < 0:
        rim.reverse()                          # counter-clockwise, as before
    levels = ((0.004, 0.0025), (0.002, 0.0065), (-0.006, 0.0085), (-0.03, 0.0105), (-0.055, 0.0125),
              (-0.051, 0.0095))
    prev = rim
    for li, (dz, out) in enumerate(levels):
        cos_ = []
        for v in rim:
            d = V((v.co.x - rc.x, v.co.y - rc.y, 0)).normalized()
            ang = math.atan2(d.y, d.x)
            wave = 0.004 * math.sin(3 * ang) if dz < -0.04 else 0.0
            z = BOOT_TOP + dz + wave
            q, n, _, _ = up_tree.find_nearest(V((v.co.x, v.co.y, z)))
            nh = V((n.x, n.y, 0))
            nh = nh.normalized() if nh.length > 1e-6 else d
            if nh.dot(d) < 0:                  # the upper's normals are not oriented yet
                nh = -nh
            cos_.append(V((q.x, q.y, z)) + nh * out)
        for _ in range(3):                     # an even leather fold round the shaft
            cos_ = [V((0.25 * cos_[i - 1].x + 0.5 * cos_[i].x + 0.25 * cos_[(i + 1) % len(cos_)].x,
                       0.25 * cos_[i - 1].y + 0.5 * cos_[i].y + 0.25 * cos_[(i + 1) % len(cos_)].y,
                       cos_[i].z)) for i in range(len(cos_))]
        ring = [bm.verts.new(c) for c in cos_]
        _ring_faces(bm, prev, ring, 0)
        prev = ring
    # ---- ankle strap round a slanted plane (high over the instep crease, low above the heel) + buckle
    pc, pn = V((cx, 0.03, 0.09)), V((0, 0.35, 1)).normalized()
    cut = bm.copy()
    bmesh.ops.delete(cut, geom=[f for f in cut.faces if f.material_index != 0], context='FACES')
    res = bmesh.ops.bisect_plane(cut, geom=cut.verts[:] + cut.edges[:] + cut.faces[:], plane_co=pc, plane_no=pn)
    on = [v.co.copy() for v in cut.verts if abs((v.co - pc).dot(pn)) < 1e-6 and v.co.z < 0.2]
    cut.free()
    uax = V((1, 0, 0))
    vax = pn.cross(uax).normalized()
    oc = sum(on, V()) / len(on)
    on.sort(key=lambda c: math.atan2((c - oc).dot(vax), (c - oc).dot(uax)))
    loop = _resample_loop(on, 64)
    W = 0.016
    secs = []
    for i, p in enumerate(loop):
        _, n, _, _ = up_tree.find_nearest(p)
        n = (n - pn * n.dot(pn)).normalized()
        secs.append((p, n))
    rings = [[], [], [], []]
    for p, n in secs:
        for k, (o_, h_) in enumerate(((0.0012, -1), (0.0042, -1), (0.0042, 1), (0.0012, 1))):
            rings[k].append(bm.verts.new(p + n * o_ + pn * h_ * W / 2))
    for k in range(4):
        _ring_faces(bm, rings[k], rings[(k + 1) % 4], 2)
    kb = max(range(64), key=lambda i: loop[i].x)          # outer side of the left foot
    p, n = secs[kb]
    t = (loop[(kb + 1) % 64] - loop[kb - 1]).normalized()
    c0 = p + n * 0.0062
    ax = (t, pn, n)
    for (dt, dv, ht, hv) in ((-0.0115, 0, 0.0015, 0.013), (0.0115, 0, 0.0015, 0.013),
                             (0, -0.0115, 0.013, 0.0015), (0, 0.0115, 0.013, 0.0015)):
        _box(bm, c0 + t * dt + pn * dv, ax, (ht, hv, 0.0017), 3)
    _box(bm, c0 + t * -0.004 + n * 0.0006, ax, (0.0075, 0.0008, 0.0009), 3)    # prong
    _box(bm, c0 + t * 0.016 + n * -0.0012, ax, (0.0016, 0.0095, 0.0012), 2)    # keeper loop
    # ---- mirror -> right boot
    vmap = {}
    for v in list(bm.verts):
        vmap[v] = bm.verts.new(V((-v.co.x, v.co.y, v.co.z)))
    for f in list(bm.faces):
        nf = bm.faces.new([vmap[v] for v in reversed(f.verts)])
        nf.material_index = f.material_index
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    bm.to_mesh(o.data)
    bm.free()
    o.name = o.data.name = "SBP_Boots"
    mids = [p_.material_index for p_ in o.data.polygons]    # clearing the slots would reset them
    o.data.materials.clear()
    for m_ in ("boots", "sole", "belt", "iron"):
        o.data.materials.append(mat(m_))
    for p_, mi in zip(o.data.polygons, mids):
        p_.material_index = mi
        p_.use_smooth = mi in (0, 2)
    o.parent = ctx.rig
    transfer_weights(ctx, o)
    a = o.modifiers.new("Armature", 'ARMATURE')
    a.object = ctx.rig
    # UVs
    vl = bpy.context.view_layer
    for x in vl.objects:
        x.select_set(False)
    vl.objects.active = o
    o.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    bpy.ops.mesh.select_all(action='SELECT')
    bpy.ops.uv.smart_project(angle_limit=math.radians(60), island_margin=0.01)
    bpy.ops.object.mode_set(mode='OBJECT')
    o.select_set(False)
    return o


TUCK_Z = 1.03     # below this the undershirt is fully inside the trousers (waistband top 1.035)


def _tuck_shirt(ctx, clear=0.0012, thick=0.002):
    """undershirt INSIDE the trousers: below TUCK_Z every vertex sits >= thick + clear inside the trousers'
    inner surface (the shirt's solidify goes outward by `thick`) and >= clear off the skin; fades out by
    TUCK_Z + 0.035, so a little fabric blouses over the waistband."""
    sh = bpy.data.objects["SBP_Undershirt"]
    tr = bpy.data.objects["SBP_Trousers"]
    bm = bmesh.new()
    bm.from_mesh(tr.data)
    bm.normal_update()
    ttree = BVHTree.FromBMesh(bm)
    bm.free()
    for _ in range(3):
        for v in sh.data.vertices:
            w = 1.0 - _sm(TUCK_Z, TUCK_Z + 0.035, v.co.z)
            if w <= 0.0:
                continue
            q, n, _, d = ttree.find_nearest(v.co)
            if q is None or d > 0.04:
                continue
            pb, nb, _, _ = ctx.bvh.find_nearest(q)
            if pb is not None and n.dot(q - pb) < 0:      # trouser normal must point away from the body
                n = -n
            s_ = (v.co - q).dot(n)
            lim = -(thick + clear)
            if s_ > lim:
                v.co -= n * (s_ - lim) * w
            pb, nb, _, _ = ctx.bvh.find_nearest(v.co)
            if pb is not None and (v.co - pb).dot(nb) < clear:
                v.co = pb + ((v.co - pb) - nb * (v.co - pb).dot(nb)) + nb * clear
    sh.data.update()


def _foot_hull(ctx, sx, gap):
    """BVH of the convex hull of one foot (body verts below the ankle, pushed out by gap); sole flat."""
    me = ctx.body.data
    pts = []
    for v in me.vertices:
        if v.co.z < 0.13 and v.co.x * sx > 0.04:
            q = v.co + v.normal * gap
            q.z = max(q.z, 0.0)
            pts.append(q)
    bm = bmesh.new()
    for q in pts:
        bm.verts.new(q)
    bmesh.ops.convex_hull(bm, input=bm.verts[:])
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context='VERTS')
    t = BVHTree.FromBMesh(bm)
    bm.free()
    return t


def _mask_covered_skin(ctx, pieces, margin=0.004, extra=None, keep_near_opening=0.09):
    """vertex group 'covered' = body verts under a closed garment (ray along the normal hits the garment
    within its gap + margin); a Mask modifier hides them. Per-piece groups 'covered_<piece>' too, so the
    game can hide skin per equipped item (#462 visibility groups)."""
    body = ctx.body
    from mathutils.kdtree import KDTree
    trees, openings = {}, {}
    for n in pieces:
        o = bpy.data.objects[n]
        bm = bmesh.new()
        bm.from_mesh(o.data)          # rest-space garment (no modifiers)
        trees[n] = BVHTree.FromBMesh(bm)
        # openings = the garment's boundary loops (sleeve ends, hems, neck): skin near them stays visible,
        # so looking into a sleeve never shows a hole
        bverts = [v.co.copy() for v in bm.verts if v.is_boundary]
        kd = KDTree(max(len(bverts), 1))
        for i, c in enumerate(bverts):
            kd.insert(c, i)
        kd.balance()
        openings[n] = kd if bverts else None
        bm.free()
    for g in [g for g in body.vertex_groups if g.name.startswith("covered")]:
        body.vertex_groups.remove(g)
    allg = body.vertex_groups.new(name="covered")
    per = {n: body.vertex_groups.new(name="covered_" + n[4:].lower()) for n in pieces}
    me = body.data
    # arms inside sleeves stay visible (user 2026-11-27) as far in as a camera can look: the forearm and the
    # lower half of the upper arm; the shoulder / upper half (deep inside the jacket) may hide, so it cannot
    # poke through the jacket when the arm lifts
    ua = {s: (ctx.rig.data.bones[f"upper_arm_{s}"].head_local, ctx.rig.data.bones[f"upper_arm_{s}"].tail_local)
          for s in ("l", "r")}

    def visible_arm(i, c):
        w = ctx.w[i]
        s = "l" if c.x >= 0 else "r"
        if w.get(f"lower_arm_{s}", 0) + w.get(f"hand_{s}", 0) > 0.3:
            return True
        if w.get(f"upper_arm_{s}", 0) > 0.3:
            h, t = ua[s]
            return (c - h).dot(t - h) / (t - h).length_squared > 0.45
        return False
    for v in me.vertices:
        hit_any = False
        if visible_arm(v.index, v.co):
            continue
        for n, t in trees.items():
            loc, nrm, _, d = t.ray_cast(v.co + v.normal * 0.0005, v.normal, 0.05)
            if loc is None:
                continue
            # covered when a few neighbouring directions are blocked too (not just grazing the hem)
            ok = 0
            for off in (V((0.004, 0, 0)), V((-0.004, 0, 0)), V((0, 0, 0.004)), V((0, 0, -0.004))):
                l2, _, _, _ = t.ray_cast(v.co + off + v.normal * 0.0005, v.normal, 0.05)
                ok += l2 is not None
            if ok == 4:
                per[n].add([v.index], 1.0, 'REPLACE')
                near = openings[n].find(v.co)[2] if openings[n] else 1e9
                if near > keep_near_opening:
                    hit_any = True
        if extra and extra(v.co):
            hit_any = True
        if hit_any:
            allg.add([v.index], 1.0, 'REPLACE')
    m = body.modifiers.get("HideCovered") or body.modifiers.new("HideCovered", 'MASK')
    m.vertex_group, m.invert_vertex_group = "covered", True
    # mask before the armature so the topology is fixed
    body.modifiers.move(body.modifiers.find("HideCovered"), 0)


def _strip(name, pts, widths, normals, color, thickness=0.004):
    """a flat strip along pts (polyline), width per point, facing normals; returns object."""
    drop(name)
    bm = bmesh.new()
    rows = []
    for i, p in enumerate(pts):
        t = (pts[min(i + 1, len(pts) - 1)] - pts[max(i - 1, 0)]).normalized()
        side = normals[i].cross(t).normalized()
        rows.append((bm.verts.new(p - side * widths[i] / 2), bm.verts.new(p + side * widths[i] / 2)))
    for a, b in zip(rows, rows[1:]):
        bm.faces.new((a[0], a[1], b[1], b[0]))
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    o = bpy.data.objects.new(name, me)
    coll().objects.link(o)
    me.materials.append(mat(color))
    s = o.modifiers.new("Solidify", 'SOLIDIFY')
    s.thickness, s.offset = thickness, 0.0
    return o


def _bind_rigid(o, rig, bone):
    o.parent = rig
    vg = o.vertex_groups.new(name=bone)
    vg.add(list(range(len(o.data.vertices))), 1.0, 'REPLACE')
    a = o.modifiers.new("Armature", 'ARMATURE')
    a.object = rig


def _surface_bvh(names, posed=False):
    """BVH of garments in rest space, each pushed out by its own solidify thickness (outer skin)."""
    bm = bmesh.new()
    for n in names:
        o = bpy.data.objects[n]
        t = 0.0
        sol = o.modifiers.get("Solidify")
        if sol and sol.offset > 0:
            t = sol.thickness
        tmp = bmesh.new()
        if posed:
            pm = _posed_mesh(o)
            tmp.from_mesh(pm)
            bpy.data.meshes.remove(pm)
        else:
            tmp.from_mesh(o.data)
        tmp.normal_update()
        for v in tmp.verts:
            v.co += v.normal * t
        m = bpy.data.meshes.new("_tmp")
        tmp.to_mesh(m)
        tmp.free()
        bm.from_mesh(m)
        bpy.data.meshes.remove(m)
    t = BVHTree.FromBMesh(bm)
    bm.free()
    return t


def _scarf_tails(ctx, lift=0.0045):
    """Two tails hanging down the back from the scarf knot. Each tail is grown ON the outer surface of
    the scarf + jacket (ray cast from behind at every step, then lifted `lift`), so it never cuts into
    the back; a 3-bone spring chain follows the same path, rooted on the chest."""
    rig = ctx.rig
    surf = _surface_bvh(["SBP_Scarf", "SBP_Jacket"])
    N = 13
    paths = {}
    for s, sx in (("l", 1), ("r", -1)):
        pts, nrms = [], []
        for k in range(N):
            t = k / (N - 1)
            z = 1.47 - 0.25 * t
            x = sx * (0.018 + 0.03 * t)
            hit, n, _, _ = surf.ray_cast(V((x, 0.35, z)), V((0, -1, 0)), 1.0)
            if hit is None:
                hit, n = V((x, 0.11, z)), V((0, 1, 0))
            if n.y < 0:
                n = -n
            pts.append(hit + n * lift)
            nrms.append(n)
        # relax the path a little so it drapes instead of tracing every fold
        for _ in range(3):
            for k in range(1, N - 1):
                pts[k] = pts[k].lerp((pts[k - 1] + pts[k + 1]) / 2, 0.4)
        for k in range(N):              # but never below the surface
            hit, n, _, _ = surf.ray_cast(V((pts[k].x, 0.35, pts[k].z)), V((0, -1, 0)), 1.0)
            if hit is not None and pts[k].y < hit.y + lift:
                pts[k].y = hit.y + lift
        paths[s] = (pts, nrms)
    vl = bpy.context.view_layer
    vl.objects.active = rig
    bpy.ops.object.mode_set(mode='EDIT')
    eb = rig.data.edit_bones
    chains = {}
    for s, (pts, _) in paths.items():
        joints = [pts[0], pts[4], pts[8], pts[12]]
        names = []
        for k in range(3):
            n = f"scarf_tail_{s}_{k + 1:02d}"
            if n in eb:
                eb.remove(eb[n])
            b = eb.new(n)
            b.head, b.tail = joints[k], joints[k + 1]
            b.parent = eb["chest"] if k == 0 else eb[names[-1]]
            b.use_connect = k > 0
            names.append(n)
        chains[s] = (joints, names)
    bpy.ops.object.mode_set(mode='OBJECT')
    for s, (pts, nrms) in paths.items():
        joints, names = chains[s]
        widths = [0.05 - 0.01 * (k / (N - 1)) for k in range(N)]
        o = _strip(f"SBP_ScarfTail_{s}", pts, widths, nrms, "scarf", 0.004)
        o.modifiers["Solidify"].offset = 1.0        # thickness grows outward, away from the back
        o.parent = rig
        for n in names:
            o.vertex_groups.new(name=n)
        for v in o.data.vertices:
            best = min(range(3), key=lambda k: _seg_dist(v.co, joints[k], joints[k + 1]))
            o.vertex_groups[names[best]].add([v.index], 1.0, 'REPLACE')
        a = o.modifiers.new("Armature", 'ARMATURE')
        a.object = rig


def _scarf(ctx, N=40, sides=10):
    """Scarf = two loose wraps of a soft rounded tube round the neck, plus a small knot at the front left.
    Every ring point sits just outside the OUTERMOST layer under it (collar, shirt, skin): a ray from
    outside toward the neck axis finds that layer. Closed tubes with outward normals (no solidify)."""
    import bmesh
    drop("SBP_Scarf")
    under = _surface_bvh(["SBP_Jacket", "SBP_Undershirt"])
    rig = ctx.rig
    a0 = rig.data.bones["neck"].head_local
    a1 = rig.data.bones["head"].head_local

    def axis(z):
        t = (z - a0.z) / (a1.z - a0.z)
        return a0.lerp(a1, t)

    def outer(z, d):
        o = axis(z)
        best = None
        for tree in (under, ctx.bvh):
            hit, _, _, _ = tree.ray_cast(o + d * 0.25, -d, 0.25)
            if hit is not None and (best is None or (hit - o).dot(d) > (best - o).dot(d)):
                best = hit
        return best if best is not None else o + d * 0.06

    bm = bmesh.new()
    # z, half height, half depth, extra lift off the layer below, phase - the upper wrap rides over the lower
    wraps = ((1.474, 0.0175, 0.0085, 0.000, 0.0), (1.497, 0.0160, 0.0080, 0.0045, 1.7))
    for z0, rz, rr, lift, ph in wraps:
        rings = []
        for k in range(N):
            th = 2 * math.pi * k / N                     # 0 = back (+y), pi = front
            d = V((math.sin(th), math.cos(th), 0))
            z = z0 - 0.011 * (1 - math.cos(th)) / 2      # dips at the front like the neckline
            fold = 1 + 0.22 * math.sin(3 * th + ph) + 0.10 * math.sin(7 * th + 2 * ph)
            zf = 1 + 0.10 * math.sin(5 * th + ph)
            c = outer(z, d) + d * (rr * fold + 0.0015 + lift)
            ring = []
            for j in range(sides):
                a = 2 * math.pi * j / sides
                ca, sa = math.cos(a), math.sin(a)
                ex = math.copysign(abs(ca) ** 0.7, ca)          # rounded-rectangle (fabric band) section
                ez = math.copysign(abs(sa) ** 0.7, sa)
                ring.append(bm.verts.new(c + V((0, 0, 1)) * (rz * zf * ez) + d * (rr * fold * ex)))
            rings.append(ring)
        for k in range(N):
            r0, r1 = rings[k], rings[(k + 1) % N]
            for j in range(sides):
                bm.faces.new((r0[j], r0[(j + 1) % sides], r1[(j + 1) % sides], r1[j]))
    # knot: a squashed ball at the front left, bridging the two wraps
    th = math.pi - 0.45
    d = V((math.sin(th), math.cos(th), 0))
    c = outer(1.482, d) + d * 0.019
    side = V((0, 0, 1)).cross(d).normalized()
    ball = bmesh.ops.create_uvsphere(bm, u_segments=14, v_segments=10, radius=1.0)
    for v in ball["verts"]:
        q = v.co
        v.co = c + side * (q.x * 0.022) + d * (q.y * 0.015) + V((0, 0, 1)) * (q.z * 0.024)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces[:])
    me = bpy.data.meshes.new("SBP_Scarf")
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = True
    o = bpy.data.objects.new("SBP_Scarf", me)
    coll().objects.link(o)
    me.materials.append(mat("scarf"))
    o.parent = rig
    transfer_weights(ctx, o)
    a = o.modifiers.new("Armature", 'ARMATURE')
    a.object = rig
    return o


def _drop_scarf_tails(rig):
    for s in ("l", "r"):
        drop(f"SBP_ScarfTail_{s}")
    names = [b.name for b in rig.data.bones if b.name.startswith("scarf_tail_")]
    if not names:
        return
    vl = bpy.context.view_layer
    hidden = rig.hide_get()
    rig.hide_set(False)
    vl.objects.active = rig
    bpy.ops.object.mode_set(mode='EDIT')
    for n in names:
        rig.data.edit_bones.remove(rig.data.edit_bones[n])
    bpy.ops.object.mode_set(mode='OBJECT')
    rig.hide_set(hidden)


def _seg_dist(p, a, b):
    ab = b - a
    t = max(0.0, min(1.0, (p - a).dot(ab) / ab.length_squared))
    return (p - (a + ab * t)).length


def _satchel(ctx):
    """satchel on the right hip, strap from the left shoulder across the chest and back."""
    rig, bvh = ctx.rig, ctx.bvh
    # strap path: left shoulder top -> across the chest -> right hip (front), and back over the shoulder
    ctrl_f = [V((0.11, -0.02, 1.47)), V((0.07, -0.10, 1.36)), V((0.0, -0.13, 1.24)), V((-0.08, -0.12, 1.12)),
              V((-0.15, -0.07, 1.00))]
    ctrl_b = [V((0.11, -0.02, 1.47)), V((0.09, 0.08, 1.38)), V((0.0, 0.11, 1.24)), V((-0.09, 0.10, 1.12)),
              V((-0.155, 0.04, 1.00))]
    for tag, ctrl in (("front", ctrl_f), ("back", ctrl_b)):
        pts, nrm = [], []
        for a, b in zip(ctrl, ctrl[1:]):
            for k in range(6):
                q = a + (b - a) * (k / 6)
                p, n, _, _ = bvh.find_nearest(q)
                pts.append(p + n * 0.017)
                nrm.append(n)
        p, n, _, _ = bvh.find_nearest(ctrl[-1])
        pts.append(p + n * 0.017)
        nrm.append(n)
        o = _strip(f"SBP_SatchelStrap_{tag}", pts, [0.035] * len(pts), nrm, "belt", 0.004)
        # strap weights: nearest body vertex's weights
        o.parent = rig
        transfer_weights(ctx, o)
        a = o.modifiers.new("Armature", 'ARMATURE')
        a.object = rig
    # the bag: rounded box on the right hip, slightly behind
    drop("SBP_Satchel")
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    bmesh.ops.scale(bm, vec=(0.05, 0.19, 0.15), verts=bm.verts)
    bmesh.ops.bevel(bm, geom=list(bm.edges), offset=0.012, segments=2, affect='EDGES')
    rot = Matrix.Rotation(math.radians(-12), 4, 'Z')
    bmesh.ops.transform(bm, matrix=Matrix.Translation(V((-0.205, 0.02, 0.92))) @ rot, verts=bm.verts)
    me = bpy.data.meshes.new("SBP_Satchel")
    bm.to_mesh(me)
    bm.free()
    o = bpy.data.objects.new("SBP_Satchel", me)
    coll().objects.link(o)
    me.materials.append(mat("satchel"))
    _bind_rigid(o, rig, "hips")
