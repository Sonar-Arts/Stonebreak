"""SB_Player rebuild (#462) - Blender design/measure build.

Run inside Blender:  g = {}; exec(open(PATH).read(), g); g['build_body']()
Blender space: Z up, character faces -Y, character LEFT = +X.
Open Mason space (Y up, faces -Z, right = +X):  om = (-bx, bz, by).

Body = Blender Studio "Human Base Meshes" v1.4.1 realistic male (CC0, vendor/), user-approved 2026-11-27:
  1. multires sculpt baked into the 10.6k-quad cage (Apply Base);
  2. uniform scale so the eyes sit at EYE_Z with the soles on z = 0 (old metrics kept: eye 1.628);
  3. head +4% about the eyes (FF8-style mix, user-approved);
  4. "lean" pass (candidate C, user-approved): smooth 0.5 x 3 + deflate 5 mm on torso/arms/legs (head,
     hands, feet untouched), shoulders 14 mm narrower per side, arms ride in with them.
Topology, UVs and face loops of the base mesh are kept.
(sbp_procedural_attempt.py = the rejected procedural loft body, kept for reference.)
"""
import bpy, math, os
from mathutils import Vector as V, Matrix

# this folder: next to the open design .blend (art/player/SB_Player in the Stonebreak repo); SBP_HERE overrides
HERE = os.environ.get("SBP_HERE") or (os.path.dirname(bpy.data.filepath) if bpy.data.filepath else os.getcwd())
HBM = os.path.join(HERE, "vendor/human-base-meshes-bundle-v1.4.1/human_base_meshes_bundle.blend")
COLL = "NEW_Player"

EYE_Z = 1.628             # old metric, = camera height (eyes socket)
HEAD_SCALE = 1.04
LEAN_SMOOTH = (0.5, 3)    # factor, iterations
LEAN_DEFLATE = 0.005      # m, along normals
LEAN_SHOULDER = 0.014     # m per side
# source-file facts (Human Base Meshes v1.4.1, realistic male, after Apply Base)
SRC_EYE = V((0.0329, -0.1222, 1.5737))    # eye centre in the body's local space


def coll():
    c = bpy.data.collections.get(COLL) or bpy.data.collections.new(COLL)
    if c.name not in bpy.context.scene.collection.children:
        bpy.context.scene.collection.children.link(c)
    return c


def drop(name):
    o = bpy.data.objects.get(name)
    if o:
        bpy.data.objects.remove(o, do_unlink=True)


def _ctx(ob):
    return bpy.context.temp_override(object=ob, active_object=ob, selected_objects=[ob],
                                     selected_editable_objects=[ob])


def _sm(a, b, x):
    t = min(1.0, max(0.0, (x - a) / (b - a)))
    return t * t * (3 - 2 * t)


def build_body(suffix=""):
    names = ['GEO-body_male_realistic', 'GEO-body_male_realistic.eye.L', 'GEO-body_male_realistic.eye.R']
    with bpy.data.libraries.load(HBM, link=False) as (src, dst):
        dst.objects = names
    body, eye_l, eye_r = dst.objects
    for n in ("SB_Body", "SB_Eye_l", "SB_Eye_r"):
        drop(n + suffix)
    c = coll()
    for o in (body, eye_l, eye_r):
        c.objects.link(o)
    # 1. bake the sculpt into the cage
    with _ctx(body):
        bpy.ops.object.multires_base_apply(modifier="Multires")
    body.modifiers.clear()
    # eyes: their parent offset in the source file is stale; re-centre them in the body's local space
    for e, sx in ((eye_l, 1), (eye_r, -1)):
        vs = [e.matrix_world @ v.co for v in e.data.vertices]   # keep the eye's rotation
        cen = sum(vs, V()) / len(vs)
        target = V((SRC_EYE.x * sx, SRC_EYE.y, SRC_EYE.z))
        for v, w in zip(e.data.vertices, vs):
            v.co = w - cen + target
        e.parent = None
        e.matrix_world = Matrix.Identity(4)
    body.parent = None
    body.matrix_world = Matrix.Identity(4)
    # 2 + 3. scale to the metrics, enlarge the head about the eyes
    zmin = min(v.co.z for v in body.data.vertices)
    s = EYE_Z / (SRC_EYE.z - zmin)
    eye = V((0, SRC_EYE.y * s, EYE_Z))

    def xf(p):
        p = V((p.x * s, p.y * s, (p.z - zmin) * s))
        k = 1 + (HEAD_SCALE - 1) * _sm(1.46, 1.53, p.z)
        return eye + (p - eye) * k

    for o in (body, eye_l, eye_r):
        for v in o.data.vertices:
            v.co = xf(v.co)
        o.data.update()
    # 4. lean pass
    wrist = V((0.388, -0.07, 0.905))
    hand_dir = (V((0.438, -0.115, 0.738)) - wrist).normalized()

    def lean_w(p):
        m = V((abs(p.x), p.y, p.z))
        w = _sm(0.10, 0.16, p.z) * (1 - _sm(1.43, 1.49, p.z))
        if m.x > 0.3:
            w *= 1 - _sm(-0.05, -0.01, (m - wrist).dot(hand_dir))
        return w

    vg = body.vertex_groups.new(name="lean")
    for v in body.data.vertices:
        vg.add([v.index], lean_w(v.co), 'REPLACE')
    m1 = body.modifiers.new("smooth", 'SMOOTH')
    m1.factor, m1.iterations, m1.vertex_group = LEAN_SMOOTH[0], LEAN_SMOOTH[1], "lean"
    m2 = body.modifiers.new("deflate", 'DISPLACE')
    m2.direction, m2.mid_level, m2.strength, m2.vertex_group = 'NORMAL', 0.0, -LEAN_DEFLATE, "lean"
    with _ctx(body):
        bpy.ops.object.modifier_apply(modifier="smooth")
        bpy.ops.object.modifier_apply(modifier="deflate")
    body.vertex_groups.clear()
    for v in body.data.vertices:
        p = v.co
        ax = abs(p.x)
        w = 1.0 if (ax > 0.20 and p.z > 0.70) else \
            _sm(1.18, 1.40, p.z) * _sm(0.05, 0.19, ax) * (1 - _sm(1.46, 1.52, p.z))
        p.x -= math.copysign(LEAN_SHOULDER * w, p.x)
    body.data.update()
    groin_relax(body)
    for o, n in ((body, "SB_Body"), (eye_l, "SB_Eye_l"), (eye_r, "SB_Eye_r")):
        o.name = n + suffix
        o.data.name = n + suffix
    return body, eye_l, eye_r


def groin_relax(body, iters=40):
    """Neutral, underwear-like groin (a game player body carries no genital anatomy): weighted Laplacian
    relax of the front groin, then flattened a little toward the body. Weights are untouched."""
    import bmesh

    def w(c):
        if c.y > 0.02:
            return 0.0
        a = 1 - _sm(0.035, 0.07, abs(c.x))
        b = _sm(0.73, 0.77, c.z) * (1 - _sm(0.92, 0.96, c.z))
        return a * b
    bm = bmesh.new()
    bm.from_mesh(body.data)
    ws = {v: w(v.co) for v in bm.verts}
    act = [v for v in bm.verts if ws[v] > 0]
    for _ in range(iters):
        new = {}
        for v in act:
            nb = [e.other_vert(v).co for e in v.link_edges]
            avg = sum(nb, V()) / len(nb)
            new[v] = v.co + (avg - v.co) * 0.5 * ws[v]
        for v, c in new.items():
            v.co = c
    bm.to_mesh(body.data)
    bm.free()
    body.data.update()


# ---------------------------------------------------------------- rig
# Joint centres measured on the approved body (left side; right = mirror x), 2026-11-27:
#   elbow  = crossing of the upper-arm and forearm edge-ring axes (gap 0.4 mm)
#   shoulder = on the upper-arm axis, 38 mm under the acromion top (z 1.413)
#   wrist  = the wrist edge ring + 10 mm into the hand
#   knee   = knee edge ring; hip = thigh-ring axis extended to 95 mm above the crotch (z 0.79)
#   ankle  = between the malleoli (shin rings), ball/toe from the sole
#   fingers = closed 8-vertex edge rings around each finger (fit_fingers), phalanx ratios below
LM = dict(
    hips=V((0, 0.000, 0.940)), spine=V((0, 0.005, 1.050)), chest=V((0, -0.005, 1.200)),
    chest_top=V((0, 0.005, 1.400)), neck=V((0, 0.000, 1.455)), head=V((0, -0.010, 1.535)),
    head_top=V((0, -0.010, 1.748)),
    clavicle=V((0.020, -0.005, 1.420)), shoulder=V((0.1615, 0.0273, 1.375)),
    elbow=V((0.3013, -0.0065, 1.1012)), wrist=V((0.3765, -0.0680, 0.9050)),
    hip=V((0.0925, -0.030, 0.885)), knee=V((0.136, 0.012, 0.500)), ankle=V((0.172, 0.045, 0.082)),
    ball=V((0.190, -0.041, 0.025)), toe=V((0.199, -0.099, 0.020)),
)
EYES = V((0, -0.1259, EYE_Z))
PHALANX = {"index": (0.46, 0.29, 0.25), "middle": (0.47, 0.30, 0.23), "ring": (0.47, 0.30, 0.23),
           "little": (0.48, 0.27, 0.25)}
THUMB = (0.045, 0.033, 0.030)   # metacarpal, proximal, distal (m)


def _edge_loop(e0, v0, maxn=40):
    verts, e, v = [v0], e0, e0.other_vert(v0)
    for _ in range(maxn):
        if v == v0:
            return verts
        verts.append(v)
        if len(v.link_edges) != 4:
            return None
        fe = set(e.link_faces)
        nxt = [x for x in v.link_edges if x != e and not (set(x.link_faces) & fe)]
        if len(nxt) != 1:
            return None
        e = nxt[0]
        v = e.other_vert(v)
    return None


def fit_fingers(body):
    """Per finger (left hand): centreline from the closed edge rings, tip to knuckle."""
    import bmesh, heapq
    bm = bmesh.new()
    bm.from_mesh(body.data)
    bm.verts.ensure_lookup_table()
    W = LM["wrist"]
    tipguess = V((0.424, -0.115, 0.738))
    hd = (tipguess - W).normalized()
    hand = [v for v in bm.verts if v.co.x > 0.29 and (v.co - W).dot(hd) > -0.02]
    hs = set(hand)
    src = [v for v in hand if abs((v.co - W).dot(hd) + 0.015) < 0.006]
    dist = {v: 0.0 for v in src}
    pq = [(0.0, v.index) for v in src]
    heapq.heapify(pq)
    while pq:
        d, i = heapq.heappop(pq)
        v = bm.verts[i]
        if d > dist.get(v, 1e9):
            continue
        for e in v.link_edges:
            o = e.other_vert(v)
            if o in hs:
                nd = d + e.calc_length()
                if nd < dist.get(o, 1e9):
                    dist[o] = nd
                    heapq.heappush(pq, (nd, o.index))
    # tips = geodesic maxima
    tips = []
    for v in hand:
        ring, front = {v}, {v}
        for _ in range(6):
            nf = {e.other_vert(x) for x in front for e in x.link_edges if e.other_vert(x) in hs} - ring
            ring |= nf
            front = nf
        if all(dist.get(o, 0) <= dist.get(v, 0) for o in ring):
            tips.append(v)
    tips.sort(key=lambda v: dist[v])
    thumb = tips[0]                                   # shortest
    others = sorted(tips[1:5], key=lambda v: v.co.y)  # front (-Y) to back: index..little
    out = {}
    for name, tv in zip(("thumb", "index", "middle", "ring", "little"), [thumb] + others):
        v, path = tv, [tv]
        while dist[v] > 0.002:
            n = min((e.other_vert(v) for e in v.link_edges if e.other_vert(v) in hs),
                    key=lambda o: dist.get(o, 1e9))
            if dist[n] >= dist[v]:
                break
            v = n
            path.append(v)
        cents, seen = [tv.co.copy()], set()
        for i, pv in enumerate(path[1:], 1):
            t = (path[i - 1].co - pv.co).normalized()
            for e in sorted(pv.link_edges, key=lambda e: abs((e.other_vert(pv).co - pv.co).normalized().dot(t))):
                lp = _edge_loop(e, pv)
                if lp and len(lp) <= 16:
                    key = frozenset(x.index for x in lp)
                    if key not in seen:
                        seen.add(key)
                        cents.append(sum((x.co for x in lp), V()) / len(lp))
                break
        out[name] = cents     # tip first
    bm.free()
    return out


def _along(poly, s):
    """point at arc length s along poly (first point = 0); extrapolates past the end."""
    acc = 0.0
    for a, b in zip(poly, poly[1:]):
        l = (b - a).length
        if acc + l >= s:
            return a + (b - a) * ((s - acc) / l)
        acc += l
    a, b = poly[-2], poly[-1]
    return b + (b - a).normalized() * (s - acc)


def finger_joints(cents):
    """knuckle -> tip joints (4 points) from ring centroids (tip first)."""
    base = cents[1:]                        # ring centroids, tip ring first
    d = (base[-1] - base[-3]).normalized()  # direction toward the palm
    mcp = base[-1] + d * 0.018              # knuckle: 18 mm past the last free ring (web)
    poly = [mcp] + list(reversed(base)) + [cents[0]]
    L = sum((b - a).length for a, b in zip(poly, poly[1:]))
    return poly, L


def build_rig(body=None, fingers=None):
    body = body or bpy.data.objects["SB_Body"]
    fingers = fingers or fit_fingers(body)
    drop("SB_Player_Rig")
    arm = bpy.data.armatures.new("SB_Player_Rig")
    rig = bpy.data.objects.new("SB_Player_Rig", arm)
    coll().objects.link(rig)
    rig.show_in_front = True
    arm.display_type = 'OCTAHEDRAL'
    vl = bpy.context.view_layer
    for o in vl.objects:
        o.select_set(False)
    vl.objects.active = rig
    rig.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    eb = arm.edit_bones

    def bone(name, h, t, parent=None, connect=False, deform=True):
        b = eb.new(name)
        b.head, b.tail, b.use_deform = V(h), V(t), deform
        if parent:
            b.parent = eb[parent]
            b.use_connect = connect
        return b

    m = LM
    bone("root", (0, 0, 0), (0, 0.15, 0), deform=False)
    bone("hips", m["hips"], m["spine"], "root")
    bone("spine", m["spine"], m["chest"], "hips", True)
    bone("chest", m["chest"], m["chest_top"], "spine", True)
    bone("neck", m["neck"], m["head"], "chest")
    bone("head", m["head"], m["head_top"], "neck", True)
    for s, sx in (("l", 1), ("r", -1)):
        X = lambda v: V((v.x * sx, v.y, v.z))
        bone(f"shoulder_{s}", X(m["clavicle"]), X(m["shoulder"]), "chest")
        bone(f"upper_arm_{s}", X(m["shoulder"]), X(m["elbow"]), f"shoulder_{s}", True)
        bone(f"lower_arm_{s}", X(m["elbow"]), X(m["wrist"]), f"upper_arm_{s}", True)
        knuck = None
        for fn in ("index", "middle", "ring", "little"):
            poly, L = finger_joints(fingers[fn])
            r = PHALANX[fn]
            j = [_along(poly, 0), _along(poly, L * r[0]), _along(poly, L * (r[0] + r[1])), _along(poly, L)]
            if fn == "middle":
                knuck = j[0]
            prev = f"hand_{s}"
            for i, seg in enumerate(("proximal", "intermediate", "distal")):
                bone(f"{fn}_{seg}_{s}", X(j[i]), X(j[i + 1]), None, i > 0)
                eb[f"{fn}_{seg}_{s}"]["_parent"] = prev
                prev = f"{fn}_{seg}_{s}"
        bone(f"hand_{s}", X(m["wrist"]), X(knuck), f"lower_arm_{s}", True)
        # thumb: tip-first ring centroids; IP / MCP back from the tip, CMC toward the wrist
        tc = fingers["thumb"]
        poly = list(reversed(tc))                 # base ring -> tip
        Lt = sum((b - a).length for a, b in zip(poly, poly[1:]))
        ip = _along(poly, Lt - THUMB[2])
        mcp = _along(poly, Lt - THUMB[2] - THUMB[1])
        toward = (m["wrist"] + V((0, -0.012, 0)) - mcp).normalized()
        cmc = mcp + toward * THUMB[0]
        for i, (h, t, seg) in enumerate(((cmc, mcp, "proximal"), (mcp, ip, "intermediate"), (ip, tc[0], "distal"))):
            bone(f"thumb_{seg}_{s}", X(h), X(t), f"hand_{s}" if i == 0 else
                 f"thumb_{('proximal', 'intermediate')[i - 1]}_{s}", i > 0)
        bone(f"upper_leg_{s}", X(m["hip"]), X(m["knee"]), "hips")
        bone(f"lower_leg_{s}", X(m["knee"]), X(m["ankle"]), f"upper_leg_{s}", True)
        bone(f"foot_{s}", X(m["ankle"]), X(m["ball"]), f"lower_leg_{s}", True)
        bone(f"toes_{s}", X(m["ball"]), X(m["toe"]), f"foot_{s}", True)
    for b in eb:
        if "_parent" in b:
            b.parent = eb[b["_parent"]]
            b.use_connect = b.parent.name.startswith(b.name.split("_")[0]) and \
                (b.parent.tail - b.head).length < 1e-6
            del b["_parent"]
    for b in eb:
        b.select = True
    bpy.ops.armature.calculate_roll(type='GLOBAL_NEG_Y')
    _align_hand_rolls(eb)
    bpy.ops.object.mode_set(mode='OBJECT')
    _hand_poses(rig)
    return rig


FINGERS = ("index", "middle", "ring", "little")
SEGS = ("proximal", "intermediate", "distal")


def _align_hand_rolls(eb):
    """Finger bones: local X = the knuckle hinge, +X rotation closes the finger toward the palm (Z -> palm).
    The palm side comes from the hand's own rest curl (the base mesh's fingers are slightly bent), so it is
    right whatever the hand's orientation. Thumb: Z along its own rest flexion."""
    for s in ("l", "r"):
        hd = (eb[f"hand_{s}"].tail - eb[f"hand_{s}"].head).normalized()
        kl = (eb[f"little_proximal_{s}"].head - eb[f"index_proximal_{s}"].head).normalized()
        palm = hd.cross(kl).normalized()
        # rest curl of the middle finger says which side the palm is on
        p, d = eb[f"middle_proximal_{s}"], eb[f"middle_distal_{s}"]
        dp = (p.tail - p.head).normalized()
        tip = d.tail - p.head
        curl = tip - dp * tip.dot(dp)
        if curl.dot(palm) < 0:
            palm = -palm
        for fn in FINGERS:
            for seg in SEGS:
                eb[f"{fn}_{seg}_{s}"].align_roll(palm)
        tp, td = eb[f"thumb_proximal_{s}"], eb[f"thumb_distal_{s}"]
        dp = (tp.tail - tp.head).normalized()
        tip = td.tail - tp.head
        flex = (tip - dp * tip.dot(dp)).normalized()
        if flex.length < 1e-6:
            flex = palm
        for seg in SEGS:
            eb[f"thumb_{seg}_{s}"].align_roll(flex)


# hand poses (degrees about each finger bone's local X = close): reusable by every clip.
# USER 2026-11-27: the walk and run clips close the hands into fists.
HAND_POSES = {
    "fist": {"proximal": 85, "intermediate": 100, "distal": 70,
             "thumb_proximal": 20, "thumb_intermediate": 40, "thumb_distal": 45},
    "relaxed": {"proximal": 18, "intermediate": 24, "distal": 14,
                "thumb_proximal": 6, "thumb_intermediate": 10, "thumb_distal": 10},
}


def set_hand_pose(rig, pose, sides=("l", "r"), weight=1.0):
    P = HAND_POSES[pose]
    for s in sides:
        for fn in FINGERS + ("thumb",):
            for seg in SEGS:
                key = f"thumb_{seg}" if fn == "thumb" else seg
                pb = rig.pose.bones[f"{fn}_{seg}_{s}"]
                pb.rotation_mode = 'XYZ'
                pb.rotation_euler = (math.radians(P[key] * weight), 0, 0)


def _hand_poses(rig):
    """one-frame actions SB_hand_<pose> (fake user) so clips can paste/blend them."""
    for pose in HAND_POSES:
        name = f"SB_hand_{pose}"
        act = bpy.data.actions.get(name)
        if act:
            bpy.data.actions.remove(act)
        act = bpy.data.actions.new(name)
        act.use_fake_user = True
        rig.animation_data_create()
        prev = rig.animation_data.action
        rig.animation_data.action = act
        set_hand_pose(rig, pose)
        for s in ("l", "r"):
            for fn in FINGERS + ("thumb",):
                for seg in SEGS:
                    rig.pose.bones[f"{fn}_{seg}_{s}"].keyframe_insert("rotation_euler", frame=1)
        rig.animation_data.action = prev
        for pb in rig.pose.bones:
            if pb.name.split("_")[0] in FINGERS + ("thumb",):
                pb.rotation_euler = (0, 0, 0)


# ---------------------------------------------------------------- sockets
def build_sockets(rig=None, body=None):
    """Character sockets as empties parented to their bones (export reads their rest matrices).
    grip_* = palm centre (where a held item's grip sits), eyes = between the eyeballs (camera, metric
    eyeHeight), back = behind the shoulder blades over the jacket."""
    rig = rig or bpy.data.objects["SB_Player_Rig"]
    body = body or bpy.data.objects["SB_Body"]
    B = rig.data.bones
    co = [v.co for v in body.data.vertices]
    top = max(c.z for c in co)
    back_y = max(c.y for c in co if abs(c.x) < 0.03 and 1.25 < c.z < 1.35)
    lobe = min((c for c in co if 0.06 < c.x < 0.09 and -0.02 < c.y < 0.03 and 1.55 < c.z < 1.66),
               key=lambda c: c.z)
    out = {}
    for s, sx in (("r", -1), ("l", 1)):
        h = B[f"hand_{s}"]
        palm = h.head_local + (h.tail_local - h.head_local) * 0.75
        fing = B[f"middle_proximal_{s}"]
        # toward the palm side: the finger hinge Z points to the palm (see _align_hand_rolls)
        out[f"grip_{s}"] = ("hand_" + s, palm + fing.z_axis * 0.022)
    out["head"] = ("head", B["head"].head_local.copy())
    out["eyes"] = ("head", EYES.copy())
    out["back"] = ("chest", V((0, back_y + 0.035, 1.30)))
    out["Hatzone"] = ("head", V((0, -0.01, top + 0.012)))
    out["Hair"] = ("head", V((0, -0.01, top - 0.02)))
    out["Earring"] = ("head", V((lobe.x, lobe.y, lobe.z - 0.004)))
    c = coll()
    for name, (bone, p) in out.items():
        drop("SOCK_" + name)
        e = bpy.data.objects.new("SOCK_" + name, None)
        e.empty_display_type = 'ARROWS'
        e.empty_display_size = 0.05
        c.objects.link(e)
        e.parent = rig
        e.parent_type = 'BONE'
        e.parent_bone = bone
        bpy.context.view_layer.update()
        e.matrix_world = rig.matrix_world @ Matrix.Translation(p)
    return out


# ---------------------------------------------------------------- T pose (display / reference; bind stays A)
def pose_T(rig=None, keyframe_action=True):
    """Arms level, palms down, legs straight under the hips. Bind pose stays the A-pose (better shoulder
    deformation); the .omchar referencePose carries the T. Stored as action SB_pose_T."""
    rig = rig or bpy.data.objects["SB_Player_Rig"]
    for pb in rig.pose.bones:
        pb.matrix_basis = Matrix.Identity(4)
    bpy.context.view_layer.update()

    def aim(name, d):
        pb = rig.pose.bones[name]
        bpy.context.view_layer.update()
        cur = (pb.tail - pb.head).normalized()
        q = cur.rotation_difference(V(d).normalized())
        pb.matrix = Matrix.Translation(pb.head) @ q.to_matrix().to_4x4() @ Matrix.Translation(-pb.head) @ pb.matrix
        bpy.context.view_layer.update()

    for s, sx in (("l", 1), ("r", -1)):
        aim(f"upper_arm_{s}", (sx, 0, 0))
        aim(f"lower_arm_{s}", (sx, 0, 0))
        aim(f"hand_{s}", (sx, 0, 0))
        hip = rig.pose.bones[f"upper_leg_{s}"].head
        aim(f"upper_leg_{s}", (0.0, 0, -1))
        aim(f"lower_leg_{s}", (0.0, 0, -1))
    if keyframe_action:
        act = bpy.data.actions.get("SB_pose_T") or bpy.data.actions.new("SB_pose_T")
        act.use_fake_user = True
        rig.animation_data_create()
        prev = rig.animation_data.action
        rig.animation_data.action = act
        for pb in rig.pose.bones:
            pb.rotation_mode = 'QUATERNION'
            pb.keyframe_insert("rotation_quaternion", frame=1)
        rig.animation_data.action = prev


# ---------------------------------------------------------------- face rig
# Landmarks measured on the approved body's midline profile (2026-11-27): chin 1.51, lower lip 1.543, mouth
# line 1.55, upper lip 1.558, nose base 1.578, nose tip 1.591, eyes 1.628 (eyeball r 13 mm), brow 1.647.
FACE = dict(
    eye=V((0.0353, -0.1259, 1.628)), eye_r=0.0133,
    tmj=V((0, -0.030, 1.598)), chin=V((0, -0.140, 1.512)),
    mouth_z=1.550, corner=V((0.0245, -0.137, 1.5515)),
    lip_up=V((0, -0.150, 1.5585)), lip_lo=V((0, -0.149, 1.5425)),
    cheek=V((0.047, -0.118, 1.585)),
    brow_in=V((0.017, -0.140, 1.652)), brow_out=V((0.050, -0.128, 1.651)),
)
FACE_BONES = ("jaw", "lip_upper", "lip_lower", "lip_corner_l", "lip_corner_r", "cheek_l", "cheek_r",
              "eye_l", "eye_r", "lid_upper_l", "lid_upper_r", "lid_lower_l", "lid_lower_r",
              "brow_inner_l", "brow_inner_r", "brow_outer_l", "brow_outer_r")


def build_face_rig(rig=None, body=None):
    rig = rig or bpy.data.objects["SB_Player_Rig"]
    body = body or bpy.data.objects["SB_Body"]
    F = FACE
    vl = bpy.context.view_layer
    for o in vl.objects:
        o.select_set(False)
    rig.hide_set(False)
    vl.objects.active = rig
    rig.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    eb = rig.data.edit_bones
    for n in FACE_BONES:
        if n in eb:
            eb.remove(eb[n])
    fwd = V((0, -1, 0))

    def bone(name, h, t, parent):
        b = eb.new(name)
        b.head, b.tail = V(h), V(t)
        b.parent = eb[parent]
        b.align_roll(V((0, 0, 1)))       # local X = -global X for forward bones: +X rotation lifts the tip
        return b

    bone("jaw", F["tmj"], F["chin"], "head")
    bone("lip_upper", F["lip_up"] + V((0, 0.012, 0)), F["lip_up"] + V((0, -0.002, 0)), "head")
    bone("lip_lower", F["lip_lo"] + V((0, 0.012, 0)), F["lip_lo"] + V((0, -0.002, 0)), "jaw")
    for s, sx in (("l", 1), ("r", -1)):
        X = lambda v: V((v.x * sx, v.y, v.z))
        bone(f"lip_corner_{s}", X(F["corner"] + V((0, 0.010, 0))), X(F["corner"] + V((0, -0.002, 0))), "head")
        bone(f"cheek_{s}", X(F["cheek"] + V((0, 0.012, 0))), X(F["cheek"] + V((0, -0.004, 0))), "head")
        e = X(F["eye"])
        bone(f"eye_{s}", e, e + fwd * 0.02, "head")
        bone(f"lid_upper_{s}", e, e + fwd * 0.018 + V((0, 0, 0.004)), "head")
        bone(f"lid_lower_{s}", e, e + fwd * 0.018 - V((0, 0, 0.004)), "head")
        bone(f"brow_inner_{s}", X(F["brow_in"] + V((0, 0.010, 0))), X(F["brow_in"] + V((0, -0.003, 0))), "head")
        bone(f"brow_outer_{s}", X(F["brow_out"] + V((0, 0.010, 0))), X(F["brow_out"] + V((0, -0.003, 0))), "head")
    bpy.ops.object.mode_set(mode='OBJECT')
    clean_head_weights(body, rig)
    _face_weights(rig, body)
    for s in ("l", "r"):                  # eyeballs ride their eye bones
        e = bpy.data.objects.get(f"SB_Eye_{s}")
        if e:
            mw = e.matrix_world.copy()
            e.parent = rig
            e.parent_type = 'BONE'
            e.parent_bone = f"eye_{s}"
            e.matrix_world = mw


def clean_head_weights(body, rig):
    """The automatic weights left the face ~75% head / ~20% neck / a few % shoulders. The head (face, jaw,
    skull) must be 100% head-family; the blend to the neck happens only on the neck itself (a cylinder
    round the neck axis, z 1.50 -> 1.545) and under the jaw."""
    def sm(a, b, x):
        u = min(1.0, max(0.0, (x - a) / (b - a)))
        return u * u * (3 - 2 * u)
    hb = rig.data.bones["head"]
    nb = rig.data.bones["neck"]
    axis0, axis1 = nb.head_local, hb.tail_local
    names = {g.index: g.name for g in body.vertex_groups}
    deform = {b.name for b in rig.data.bones if b.use_deform}
    head = body.vertex_groups["head"]
    for v in body.data.vertices:
        c = v.co
        if c.z < 1.46:
            continue
        ab = axis1 - axis0
        u = max(0.0, min(1.0, (c - axis0).dot(ab) / ab.length_squared))
        r = (c - (axis0 + ab * u)).length
        in_neck = 1.0 - sm(0.058, 0.075, r)                 # 1 on the neck tube
        H = sm(1.50, 1.545, c.z) if in_neck > 0.5 else sm(1.46, 1.50, c.z)
        # under the chin / jaw: head-family from the jawline down to the throat crease
        if c.y < -0.06:
            H = max(H, sm(1.475, 1.505, c.z))
        if H <= 0:
            continue
        cur = {names[g.group]: g.weight for g in v.groups if names[g.group] in deform}
        hf = cur.get("head", 0.0)
        other = {n: w for n, w in cur.items() if n != "head"}
        ot = sum(other.values())
        tot = hf + ot or 1.0
        new_head = max(hf / tot, H)
        scale = (1 - new_head) / (ot / tot) if ot > 0 else 0.0
        head.add([v.index], new_head, 'REPLACE')
        for n, w in other.items():
            g = body.vertex_groups[n]
            nw = (w / tot) * scale
            if nw > 1e-4:
                g.add([v.index], nw, 'REPLACE')
            else:
                g.remove([v.index])


def _face_weights(rig, body):
    F = FACE

    def sm(a, b, x):
        t = min(1.0, max(0.0, (x - a) / (b - a)))
        return t * t * (3 - 2 * t)

    def blob(c, centre, r0, r1):
        d = (c - centre).length
        return 1.0 - sm(r0, r1, d)

    me = body.data
    lower = _lip_split(body)          # 0 = upper face (head), 1 = lower face (jaw), by surface distance
    mouth_c = V((0, -0.145, F["mouth_z"]))
    vg = {g.name: g for g in body.vertex_groups}
    for n in FACE_BONES:
        if n in vg:
            body.vertex_groups.remove(vg[n])
    vg = {g.name: g for g in body.vertex_groups}
    groups = {n: body.vertex_groups.new(name=n) for n in FACE_BONES if not n.startswith(("eye_", "tongue"))}
    head = vg["head"]
    for v in me.vertices:
        h = next((g.weight for g in v.groups if g.group == head.index), 0.0)
        if h < 1e-4:
            continue
        c = v.co
        front = c.y < -0.02
        w = {}
        # jaw: below a boundary that runs along the mouth line at the front and rises to the TMJ at the back
        zb = F["mouth_z"] + (F["tmj"].z - F["mouth_z"]) * sm(-0.125, -0.035, c.y)
        if front and abs(c.x) < 0.085:
            wj = 1.0 - sm(zb - 0.005, zb + 0.005, c.z)
            wj *= sm(-0.005, -0.03, c.y)                           # not behind the ear
            m = 1.0 - sm(0.03, 0.05, (c - mouth_c).length)         # around the mouth: the surface split
            if v.index in lower:
                wj = m * lower[v.index] + (1 - m) * wj
            w["jaw"] = wj
        for s, sx in (("l", 1), ("r", -1)):
            X = lambda p: V((p.x * sx, p.y, p.z))
            if c.x * sx > -0.004:
                w[f"lip_corner_{s}"] = 0.85 * blob(c, X(F["corner"]), 0.002, 0.022)
                w[f"cheek_{s}"] = 0.6 * blob(c, X(F["cheek"]), 0.006, 0.028)
                w[f"brow_inner_{s}"] = blob(c, X(F["brow_in"]), 0.004, 0.017) * sm(F["eye"].z + 0.008, F["eye"].z + 0.016, c.z)
                w[f"brow_outer_{s}"] = blob(c, X(F["brow_out"]), 0.004, 0.019) * sm(F["eye"].z + 0.008, F["eye"].z + 0.016, c.z)
                e = X(F["eye"])
                d = (c - e).length
                if c.y < e.y - 0.004 and d < 0.026:
                    ring = 1.0 - sm(0.017, 0.025, d)
                    w[f"lid_upper_{s}"] = ring * sm(e.z - 0.002, e.z + 0.004, c.z)
                    w[f"lid_lower_{s}"] = 0.7 * ring * (1.0 - sm(e.z - 0.006, e.z - 0.001, c.z))
        if abs(c.x) < 0.03:
            lo = lower.get(v.index, 0.0 if c.z > F["mouth_z"] else 1.0)
            w["lip_upper"] = blob(c, F["lip_up"], 0.006, 0.018) * (1 - lo)
            w["lip_lower"] = blob(c, F["lip_lo"], 0.010, 0.022) * lo
        # the jaw shares with what rides it (lower lip) and with the corners
        wj = w.get("jaw", 0.0)
        local = {k: x for k, x in w.items() if k != "jaw" and x > 1e-4}
        tot = sum(local.values())
        if tot > 1.0:
            local = {k: x / tot for k, x in local.items()}
            tot = 1.0
        jaw = wj * (1.0 - tot)
        rest = 1.0 - tot - jaw
        for k, x in local.items():
            groups[k].add([v.index], h * x, 'REPLACE')
        if jaw > 1e-4:
            groups["jaw"].add([v.index], h * jaw, 'REPLACE')
        head.add([v.index], h * max(rest, 0.0), 'REPLACE')


def _lip_split(body):
    """{vertex: 0..1} around the mouth: 1 = belongs to the lower face (jaw). Geodesic distance over the
    mesh from an upper seed (under the nose) vs a lower seed (the chin); the lips touch only at the
    corners and inside the mouth, so the split follows the real lip seam and the mouth can open."""
    import bmesh, heapq
    F = FACE
    bm = bmesh.new()
    bm.from_mesh(body.data)
    bm.verts.ensure_lookup_table()
    zone = lambda c: abs(c.x) < 0.07 and 1.49 < c.z < 1.61 and c.y < -0.05

    def dijkstra(seeds):
        dist = {v.index: 0.0 for v in seeds}
        pq = [(0.0, v.index) for v in seeds]
        heapq.heapify(pq)
        while pq:
            d, i = heapq.heappop(pq)
            if d > dist.get(i, 1e9):
                continue
            v = bm.verts[i]
            for e in v.link_edges:
                o = e.other_vert(v)
                if not zone(o.co):
                    continue
                nd = d + e.calc_length()
                if nd < dist.get(o.index, 1e9):
                    dist[o.index] = nd
                    heapq.heappush(pq, (nd, o.index))
        return dist
    up_seed = [v for v in bm.verts if (v.co - V((0, -0.150, 1.576))).length < 0.006 or
               (abs(abs(v.co.x) - 0.03) < 0.006 and abs(v.co.z - 1.578) < 0.006 and v.co.y < -0.10)]
    lo_seed = [v for v in bm.verts if (v.co - V((0, -0.148, 1.518))).length < 0.007 or
               (abs(abs(v.co.x) - 0.035) < 0.007 and abs(v.co.z - 1.525) < 0.007 and v.co.y < -0.09)]
    du, dl = dijkstra(up_seed), dijkstra(lo_seed)
    out = {}
    for i in set(du) | set(dl):
        a, b = du.get(i, 1e9), dl.get(i, 1e9)
        r = a / (a + b) if a + b > 0 else 0.5
        t = min(1.0, max(0.0, (r - 0.44) / 0.12))
        out[i] = t * t * (3 - 2 * t)
    bm.free()
    return out


FACE_POSES = {   # bone: (rotation_euler XYZ degrees, location m) - local space
    "neutral": {},
    # the lower lip drops further than the jaw and rolls out, so the lower teeth show
    "jaw_open": {"jaw": ((-14, 0, 0), None), "lip_lower": ((-9, 0, 0), (0, 0.0015, -0.0035))},
    # bone-local: Y = forward (bone direction), Z = up
    "smile": {"lip_corner_l": (None, (-0.002, -0.003, 0.006)), "lip_corner_r": (None, (0.002, -0.003, 0.006)),
              "cheek_l": (None, (0.0, 0.0, 0.003)), "cheek_r": (None, (0.0, 0.0, 0.003)),
              "lid_lower_l": ((8, 0, 0), None), "lid_lower_r": ((8, 0, 0), None)},
    "blink": {"lid_upper_l": ((-40, 0, 0), None), "lid_upper_r": ((-40, 0, 0), None),
              "lid_lower_l": ((6, 0, 0), None), "lid_lower_r": ((6, 0, 0), None)},
    "brows_up": {n: (None, (0.0, 0.0, 0.0045)) for n in ("brow_inner_l", "brow_inner_r", "brow_outer_l", "brow_outer_r")},
    "look_left": {"eye_l": ((0, 0, 20), None), "eye_r": ((0, 0, 20), None)},
}


def set_face_pose(rig, *poses):
    for n in FACE_BONES:
        pb = rig.pose.bones[n]
        pb.rotation_mode = 'XYZ'
        pb.rotation_euler = (0, 0, 0)
        pb.location = (0, 0, 0)
    for pose in poses:
        for n, (rot, loc) in FACE_POSES[pose].items():
            pb = rig.pose.bones[n]
            if rot:
                pb.rotation_euler = tuple(math.radians(a) for a in rot)
            if loc:
                pb.location = loc
    bpy.context.view_layer.update()


# ---------------------------------------------------------------- inner mouth
MOUTH = dict(
    cavity_centre=V((0, -0.100, 1.553)), cavity_r=V((0.034, 0.050, 0.029)),
    cavity_open_y=-0.137,          # faces in front of this are removed (the opening behind the lips)
    occlusal_z=1.5505,             # bite plane = the mouth line
    incisor_y=-0.1465,             # front of the upper incisors, just behind the lips
    jaw_scale=0.92,
    gum_split_z=1.548,             # the gap between upper gum/palate and lower gum/tongue
)


def _mat(name, col, rough=0.6):
    m = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    m.use_nodes = True
    bsdf = next((n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED"), None)
    if bsdf:
        bsdf.inputs["Base Color"].default_value = col + (1.0,)
        bsdf.inputs["Roughness"].default_value = rough
    m.diffuse_color = col + (1.0,)
    return m


def _bind_split(o, rig, up_bone, lo_bone, split_z, band):
    """weights: above split_z -> up_bone, below -> lo_bone, smooth over `band`."""
    for g in list(o.vertex_groups):
        o.vertex_groups.remove(g)
    gu, gl = o.vertex_groups.new(name=up_bone), o.vertex_groups.new(name=lo_bone)
    for v in o.data.vertices:
        t = min(1.0, max(0.0, (v.co.z - (split_z - band)) / (2 * band)))
        t = t * t * (3 - 2 * t)
        if t > 1e-4:
            gu.add([v.index], t, 'REPLACE')
        if t < 1 - 1e-4:
            gl.add([v.index], 1 - t, 'REPLACE')
    o.parent = rig
    a = o.modifiers.get("Armature") or o.modifiers.new("Armature", 'ARMATURE')
    a.object = rig


def _bind_islands(o, rig, up_bone, lo_bone, split_z):
    """each loose part (tooth) goes whole to up_bone or lo_bone by its centroid height."""
    import bmesh
    for g in list(o.vertex_groups):
        o.vertex_groups.remove(g)
    gu, gl = o.vertex_groups.new(name=up_bone), o.vertex_groups.new(name=lo_bone)
    bm = bmesh.new()
    bm.from_mesh(o.data)
    seen = set()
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
        cz = sum(x.co.z for x in comp) / len(comp)
        (gu if cz > split_z else gl).add([x.index for x in comp], 1.0, 'REPLACE')
    bm.free()
    o.parent = rig
    a = o.modifiers.get("Armature") or o.modifiers.new("Armature", 'ARMATURE')
    a.object = rig


def build_mouth(rig=None, body=None):
    """Dark open-fronted mouth cavity + CC0 'Jaw - Realistic' (gums/palate/tongue + 28 teeth) fitted to the
    mouth line; upper half rides `head`, lower half `jaw`. Returns the number of verts outside the skin."""
    import bmesh
    from mathutils.bvhtree import BVHTree
    rig = rig or bpy.data.objects["SB_Player_Rig"]
    body = body or bpy.data.objects["SB_Body"]
    M = MOUTH
    c = coll()
    for n in ("SBP_MouthCavity", "SBP_Teeth", "SBP_Gums"):
        drop(n)
    # cavity
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=24, v_segments=14, radius=1.0)
    for v in bm.verts:
        v.co = M["cavity_centre"] + V((v.co.x * M["cavity_r"].x, v.co.y * M["cavity_r"].y, v.co.z * M["cavity_r"].z))
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.calc_center_median().y < M["cavity_open_y"]], context='FACES')
    bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context='VERTS')
    bmesh.ops.reverse_faces(bm, faces=bm.faces[:])          # seen from inside
    me = bpy.data.meshes.new("SBP_MouthCavity")
    bm.to_mesh(me)
    bm.free()
    cav = bpy.data.objects.new("SBP_MouthCavity", me)
    c.objects.link(cav)
    me.materials.append(_mat("SBP_mouth", (0.22, 0.05, 0.05), 0.7))
    _bind_split(cav, rig, "head", "jaw", M["occlusal_z"], 0.004)
    # jaw asset
    with bpy.data.libraries.load(HBM, link=False) as (src, dst):
        dst.objects = ['Jaw - Realistic']
    jaw = dst.objects[0]
    jbm = bmesh.new()
    jbm.from_mesh(jaw.data)
    for v in jbm.verts:
        v.co = jaw.matrix_world @ v.co
    s = M["jaw_scale"]
    ymin = min(v.co.y for v in jbm.verts)
    # bite plane of the asset: between the lowest upper-tooth and highest lower-tooth z (teeth = small islands)
    occl = 0.0045
    off = V((0, M["incisor_y"] - ymin * s, M["occlusal_z"] - occl * s))
    for v in jbm.verts:
        v.co = v.co * s + off
    # split teeth (islands of 105 verts) from gums/palate/tongue (the big island)
    seen, islands = set(), []
    for v in jbm.verts:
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
        islands.append(comp)
    islands.sort(key=len, reverse=True)
    gums_v = set(islands[0])
    for name, keep, col, rough in (("SBP_Gums", True, (0.62, 0.30, 0.30), 0.5),
                                   ("SBP_Teeth", False, (0.93, 0.91, 0.84), 0.3)):
        b2 = jbm.copy()
        b2.verts.ensure_lookup_table()
        idx = {v.index for v in gums_v}
        kill = [v for v in b2.verts if (v.index in idx) != keep]
        bmesh.ops.delete(b2, geom=kill, context='VERTS')
        m2 = bpy.data.meshes.new(name)
        b2.to_mesh(m2)
        b2.free()
        for p in m2.polygons:
            p.use_smooth = True
        o = bpy.data.objects.new(name, m2)
        c.objects.link(o)
        m2.materials.append(_mat("SBP_" + name[4:].lower(), col, rough))
        if keep:
            _bind_split(o, rig, "head", "jaw", M["gum_split_z"], 0.0015)
        else:
            _bind_islands(o, rig, "head", "jaw", M["occlusal_z"])
    jbm.free()
    bpy.data.objects.remove(jaw, do_unlink=True)
    for n, r in (("SBP_Teeth", 0.18), ("SBP_Gums", 0.2)):     # game budget: 5.8k -> 1.0k, 4.7k -> 0.9k tris
        o = bpy.data.objects[n]
        d = o.modifiers.new("Decimate", 'DECIMATE')
        d.ratio = r
        o.modifiers.move(o.modifiers.find("Decimate"), 0)
    # validation: nothing of the mouth outside the skin (rest pose)
    bmb = bmesh.new()
    bmb.from_mesh(body.data)
    bvh = BVHTree.FromBMesh(bmb)
    bmb.free()
    out = 0
    for n in ("SBP_MouthCavity", "SBP_Gums", "SBP_Teeth"):
        for v in bpy.data.objects[n].data.vertices:
            p, nrm, _, _ = bvh.find_nearest(v.co)
            if p is not None and (v.co - p).dot(nrm) > 0.0005 and v.co.y > M["incisor_y"] + 0.012:
                out += 1
    return out


# ---------------------------------------------------------------- mouth finishing: tongue, lips, cavity rim
TONGUE = [V((0, -0.068, 1.527)), V((0, -0.098, 1.531)), V((0, -0.122, 1.533)), V((0, -0.141, 1.5335))]


def finish_mouth(rig=None, body=None):
    import bmesh
    rig = rig or bpy.data.objects["SB_Player_Rig"]
    body = body or bpy.data.objects["SB_Body"]
    _tongue_bones(rig)
    _tongue_weights(rig)
    _lip_material(body)
    _cavity_rim_weights(body)


def _tongue_bones(rig):
    vl = bpy.context.view_layer
    for o in vl.objects:
        o.select_set(False)
    rig.hide_set(False)
    vl.objects.active = rig
    rig.select_set(True)
    bpy.ops.object.mode_set(mode='EDIT')
    eb = rig.data.edit_bones
    prev = "jaw"
    for k in range(3):
        n = f"tongue_{k + 1:02d}"
        if n in eb:
            eb.remove(eb[n])
        b = eb.new(n)
        b.head, b.tail = TONGUE[k], TONGUE[k + 1]
        b.parent = eb[prev]
        b.use_connect = k > 0
        b.align_roll(V((0, 0, 1)))
        prev = n
    bpy.ops.object.mode_set(mode='OBJECT')
    rig.select_set(False)


def _tongue_weights(rig):
    """tongue = the part of the lower gums piece inside the lower teeth arch and above the mouth floor;
    weights blend along the 3-bone chain."""
    g = bpy.data.objects["SBP_Gums"]
    t = bpy.data.objects["SBP_Teeth"]
    tid = {x.index: x.name for x in t.vertex_groups}
    lowteeth = [v.co for v in t.data.vertices if v.groups and tid[v.groups[0].group] == "jaw"]

    def halfwidth(y):
        s = [p for p in lowteeth if abs(p.y - y) < 0.004]
        if s:
            return max(abs(p.x) for p in s) - 0.0045       # inside the tooth row
        return 0.030 - 0.25 * max(0.0, -0.09 - y) * 0 - 0.6 * max(0.0, y + 0.09)  # behind the molars: narrows

    def sm(a, b, x):
        u = min(1.0, max(0.0, (x - a) / (b - a)))
        return u * u * (3 - 2 * u)

    names = [f"tongue_{k + 1:02d}" for k in range(3)]
    for n in names:
        if n in g.vertex_groups:
            g.vertex_groups.remove(g.vertex_groups[n])
    gid = {x.name: x for x in g.vertex_groups}
    tg = [g.vertex_groups.new(name=n) for n in names]
    jaw = gid["jaw"]
    for v in g.data.vertices:
        c = v.co
        wj = next((x.weight for x in v.groups if x.group == jaw.index), 0.0)
        if wj < 1e-4 or c.y < -0.146 or c.y > -0.055:
            continue
        inner = halfwidth(c.y) - abs(c.x)
        T = sm(0.003, 0.0075, inner) * sm(1.526, 1.529, c.z) * sm(-0.056, -0.066, c.y)
        if T < 1e-3:
            continue
        # along the chain: inverse distance to the 3 segments
        ds = []
        for k in range(3):
            a, b = TONGUE[k], TONGUE[k + 1]
            ab = b - a
            u = max(0.0, min(1.0, (c - a).dot(ab) / ab.length_squared))
            ds.append((c - (a + ab * u)).length + 1e-4)
        inv = [1 / d ** 3 for d in ds]
        s = sum(inv)
        for k in range(3):
            w = wj * T * inv[k] / s
            if w > 1e-3:
                tg[k].add([v.index], w, 'REPLACE')
        jaw.add([v.index], wj * (1 - T), 'REPLACE')


def _lip_material(body, depth=0.0085):
    """faces of the lips (red of the lips + their inner curl) get material 'SBP_lips': within a geodesic
    band of the lip seam (the edges where the jaw/head split flips), narrowing toward the corners."""
    import bmesh, heapq
    split = _lip_split(body)
    me = body.data
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.verts.ensure_lookup_table()
    bm.faces.ensure_lookup_table()
    # the lips are separate rows that only touch: the seam = lip vertices with a vertex of the OTHER lip
    # (split side) within 4 mm
    from mathutils.kdtree import KDTree
    cand = [v for v in bm.verts if v.index in split and abs(v.co.x) < FACE["corner"].x + 0.003
            and v.co.y < -0.125 and abs(v.co.z - FACE["mouth_z"]) < 0.012]
    kd = KDTree(len(cand))
    for k, v in enumerate(cand):
        kd.insert(v.co, k)
    kd.balance()
    seam = set()
    for v in cand:
        side = split[v.index] > 0.5
        for _, k, d in kd.find_range(v.co, 0.004):
            if (split[cand[k].index] > 0.5) != side:
                seam.add(v.index)
                break
    zone = lambda c: abs(c.x) < 0.04 and 1.52 < c.z < 1.58 and c.y < -0.1
    dist = {i: 0.0 for i in seam}
    pq = [(0.0, i) for i in seam]
    heapq.heapify(pq)
    while pq:
        d, i = heapq.heappop(pq)
        if d > dist.get(i, 1e9) or d > 0.02:
            continue
        v = bm.verts[i]
        for e in v.link_edges:
            o = e.other_vert(v)
            if not zone(o.co):
                continue
            nd = d + e.calc_length()
            if nd < dist.get(o.index, 1e9):
                dist[o.index] = nd
                heapq.heappush(pq, (nd, o.index))
    cx = FACE["corner"].x + 0.002

    def lipband(c):
        u = min(1.0, abs(c.x) / cx)
        return depth * (1 - u ** 2.2) + 0.0008

    lips = _mat("SBP_lips", (0.66, 0.36, 0.34), 0.45)
    if "SBP_lips" not in [m.name for m in me.materials]:
        me.materials.append(lips)
    li = [m.name for m in me.materials].index("SBP_lips")
    n = 0
    for f in bm.faces:
        if all(dist.get(v.index, 1e9) < lipband(v.co) for v in f.verts):
            me.polygons[f.index].material_index = li
            n += 1
    bm.free()
    return n


def _cavity_rim_weights(body):
    """the cavity's front rim takes the weights of the lip skin right in front of it, so smiles, puckers and
    wide shapes carry the opening with the lips (deeper in, it keeps the head/jaw split)."""
    from mathutils.kdtree import KDTree
    cav = bpy.data.objects["SBP_MouthCavity"]
    me = body.data
    names = {g.index: g.name for g in body.vertex_groups}
    pts = [(i, v.co) for i, v in enumerate(me.vertices)
           if abs(v.co.x) < 0.045 and 1.52 < v.co.z < 1.585 and v.co.y < -0.12]
    kd = KDTree(len(pts))
    for k, (i, c) in enumerate(pts):
        kd.insert(c, k)
    kd.balance()
    for v in cav.data.vertices:
        rim = min(1.0, max(0.0, (-0.115 - v.co.y) / 0.02))     # 0 deep inside .. 1 at the opening
        if rim <= 0:
            continue
        near = kd.find_n(v.co, 4)
        acc, tot = {}, 0.0
        for _, k, d in near:
            w0 = 1 / max(d, 1e-4)
            tot += w0
            for gg in me.vertices[pts[k][0]].groups:
                n = names[gg.group]
                if n.startswith("covered"):
                    continue
                acc[n] = acc.get(n, 0.0) + gg.weight * w0
        cur = {cav.vertex_groups[gg.group].name: gg.weight for gg in v.groups}
        for n in set(acc) | set(cur):
            w = cur.get(n, 0.0) * (1 - rim) + rim * acc.get(n, 0.0) / tot
            g = cav.vertex_groups.get(n) or cav.vertex_groups.new(name=n)
            if w > 1e-3:
                g.add([v.index], w, 'REPLACE')
            elif n in cur:
                g.remove([v.index])


FACE_POSES.update({
    # visemes (bone-local: X = -global X, Y = forward, Z = up; corners: +X_l / -X_r = inward)
    "aa": {"jaw": ((-16, 0, 0), None), "lip_lower": ((-9, 0, 0), (0, 0.0015, -0.0035))},
    "oo": {"lip_corner_l": (None, (0.014, 0.007, 0)), "lip_corner_r": (None, (-0.014, 0.007, 0)),
           "lip_upper": (None, (0, 0.006, 0.0015)), "lip_lower": (None, (0, 0.006, -0.0015)),
           "jaw": ((-5, 0, 0), None)},
    "ee": {"lip_corner_l": (None, (-0.005, -0.002, 0.001)), "lip_corner_r": (None, (0.005, -0.002, 0.001)),
           "jaw": ((-4, 0, 0), None)},
    "tongue_out": {"jaw": ((-18, 0, 0), None), "lip_lower": ((-9, 0, 0), (0, 0.0015, -0.0035)),
                   "tongue_01": (None, (0, 0.026, 0.001)),
                   "tongue_02": ((-4, 0, 0), None), "tongue_03": ((-14, 0, 0), None)},
})
FACE_BONES = FACE_BONES + ("tongue_01", "tongue_02", "tongue_03")


def fix_side_weights(body=None, rig=None, r0=0.072, r1=0.092):
    """The automatic weights gave the torso's side wall under the armpit (lats) to upper_arm/shoulder
    (up to 0.99): raising the arm swung the side of the torso out with it. Skin that is not part of the
    arm tube (radial distance from the upper-arm axis > r1, blended from r0) gives its arm weight back to
    the torso (chest / spine, in proportion to what it already has; chest if none)."""
    body = body or bpy.data.objects["SB_Body"]
    rig = rig or bpy.data.objects["SB_Player_Rig"]
    names = {g.index: g.name for g in body.vertex_groups}
    G = {g.name: g for g in body.vertex_groups}
    moved = 0
    for s in ("l", "r"):
        b = rig.data.bones[f"upper_arm_{s}"]
        h, t = b.head_local, b.tail_local
        ab = t - h
        arm = (f"upper_arm_{s}", f"shoulder_{s}")
        for v in body.data.vertices:
            cur = {names[g.group]: g.weight for g in v.groups}
            wa = sum(cur.get(n, 0.0) for n in arm)
            if wa < 1e-3 or (v.co.x * (1 if s == "l" else -1)) < 0:
                continue
            u = (v.co - h).dot(ab) / ab.length_squared
            if u < 0.05:                 # at/above the shoulder joint: leave the shoulder alone
                continue
            u = min(u, 1.0)
            r = (v.co - (h + ab * u)).length
            k = min(1.0, max(0.0, (r - r0) / (r1 - r0)))
            k = k * k * (3 - 2 * k)
            if k <= 0:
                continue
            give = wa * k
            torso = {n: cur.get(n, 0.0) for n in ("chest", "spine")}
            tt = sum(torso.values())
            share = {n: (w / tt if tt > 0 else (1.0 if n == "chest" else 0.0)) for n, w in torso.items()}
            for n in arm:
                if cur.get(n, 0.0) > 0:
                    G[n].add([v.index], cur[n] * (1 - k), 'REPLACE')
            for n, f in share.items():
                if f > 0:
                    G[n].add([v.index], cur.get(n, 0.0) + give * f, 'REPLACE')
            moved += 1
    return moved
