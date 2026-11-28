"""Export the SB_Player design to glTF 2.0 (.glb) for Open Mason's native importer (OpenMason #173 / #174).

Run inside Blender with SB_Player_design.blend open (Scripting tab, or via the Blender MCP), then call
`export_player()`; the file lands in `export/SB_Player.glb` next to this script (gitignored: a build product).

What it takes care of (and restores afterwards, so the scene is unchanged):
- the body's `HideCovered` Mask modifier is switched off for the export: applying it would delete the covered skin,
  which Open Mason hides at runtime per garment instead (vertex-group masks, #172);
- every `covered_*` vertex group becomes a float point attribute `_covered_<name>` (the exporter writes attributes
  starting with `_`; the importer turns them into OMO vertex groups named `covered_<name>`);
- ALL bone influences per vertex are exported (Blender's default is 4; Open Mason has no cap since rig ABI 3);
- modifiers are applied (solidify thickness, decimation of teeth/gums) except the armature (skinned instead) and
  the mask above; the T pose is NOT applied: the armature exports in its rest (A) pose with the actions as clips.
"""

import os

import bpy

HERE = os.path.dirname(bpy.data.filepath) if bpy.data.filepath else os.getcwd()
RIG = "SB_Player_Rig"
EXPORT_PREFIXES = ("SB_Body", "SB_Eye_", "SBP_")


def _export_objects():
    return [o for o in bpy.context.view_layer.objects
            if o.type == "MESH" and o.visible_get() and o.name.startswith(EXPORT_PREFIXES)]


def _groups_to_attributes(objects):
    """covered_* vertex groups -> float point attributes `_covered_*`. Returns what to remove afterwards."""
    added = []
    for o in objects:
        names = {g.index: g.name for g in o.vertex_groups if g.name.startswith("covered")}
        if not names:
            continue
        me = o.data
        for gi, gname in names.items():
            attr_name = "_" + gname
            if attr_name in me.attributes:
                me.attributes.remove(me.attributes[attr_name])
            attr = me.attributes.new(attr_name, "FLOAT", "POINT")
            values = [0.0] * len(me.vertices)
            for v in me.vertices:
                for g in v.groups:
                    if g.group == gi:
                        values[v.index] = g.weight
                        break
            attr.data.foreach_set("value", values)
            added.append((me, attr_name))
    return added


def export_player(path=None):
    path = path or os.path.join(HERE, "export", "SB_Player.glb")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    objects = _export_objects()
    rig = bpy.data.objects[RIG]
    # remember state
    selected = [o for o in bpy.context.view_layer.objects if o.select_get()]
    active = bpy.context.view_layer.objects.active
    pose_position = rig.data.pose_position
    rig_hidden = rig.hide_get()        # a hidden rig is dropped by the selection-based export (no skin, no clips)
    masks = [(m, m.show_viewport, m.show_render) for o in objects for m in o.modifiers if m.type == "MASK"]
    added = []
    try:
        for m, _, _ in masks:
            m.show_viewport = False
            m.show_render = False
        rig.data.pose_position = "REST"
        rig.hide_set(False)
        added = _groups_to_attributes(objects)
        for o in bpy.context.view_layer.objects:
            o.select_set(False)
        for o in objects + [rig]:
            o.select_set(True)
        bpy.context.view_layer.objects.active = rig
        bpy.ops.export_scene.gltf(
            filepath=path, export_format="GLB", use_selection=True,
            export_apply=True, export_skins=True, export_all_influences=True, export_def_bones=False,
            export_attributes=True, export_morph=True, export_animations=True, export_animation_mode="ACTIONS",
            export_yup=True, export_texcoords=True, export_normals=True, export_extras=True,
            export_rest_position_armature=True)
    finally:
        for me, name in added:
            if name in me.attributes:
                me.attributes.remove(me.attributes[name])
        for m, vp, rd in masks:
            m.show_viewport, m.show_render = vp, rd
        rig.data.pose_position = pose_position
        rig.hide_set(rig_hidden)
        for o in bpy.context.view_layer.objects:
            o.select_set(o in selected)
        bpy.context.view_layer.objects.active = active
    print("exported", path, os.path.getsize(path) // 1024, "KB,", len(objects), "meshes")
    return path


if __name__ == "__main__":
    export_player()
