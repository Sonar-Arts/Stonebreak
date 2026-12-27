# Stonebreak conventions — scale, facing, clip names and asset data for the Stonebreak game target

## Scale and calibration
- World units are Stonebreak blocks; one block face is textured 16x16 px.
- A cow is the calibration reference: body ≈ 1.2 x 0.9 x 0.6 blocks, legs
  ≈ 0.5 tall. Player eye height ≈ 1.6. Keep new mobs plausible against these.
- The style is Minecraft-family: a good mob is 6–12 cuboid parts, a good
  block 1–4; detail goes in the 16 px texture, not in tiny cubes.

## Model facing and grounding
- Every model faces −Z (front −Z, right +X, up +Y) - mobs, players, blocks
  with a front, vehicles, projectiles. The game has ONE yaw rule and no
  per-model correction, so a model authored any other way faces wrong in game:
  re-author it, never offset it. (The editor's "front" camera preset shows the
  front; imports are turned to −Z by default.)
- Item sprites too: an item SBO's sprite mesh (`mesh.omo`, MCP `sbo_item_mesh`;
  without one the item is not drawn) faces −Z, and so does the canonical held frame (handle-to-tip
  diagonal on +Y, image front −Z). Grips (`held/held_grips.json` version 2, an SBO's
  `held` record) and item points are authored in that frame.
- Cube face ids (OMO 1.10): 0 = −Z front, 1 = +Z back, 2 = −X, 3 = +X, 4 top,
  5 bottom.
- The game anchors a model by its rest-pose lowest point (restMinY): feet are
  planted at position.y − legHeight automatically. So DO ground the model at
  y=0 in the editor, but never fake grounding with a translated body.

## Clip conventions
- Mob behaviour states map to clips by lowercase name (idle/wandering/grazing/
  wing_flap/flying/swimming). Author at least idle + wandering for a mob; the
  shared goose clip table is the naming reference.
- One-shot block clips (door open) play once and hold the final pose.

## Files and ids
- objectIds use the `stonebreak:` namespace (`stonebreak:cow`); shipped files
  carry the `SB_` prefix (`SB_Cow.sbe`, `SB_Oak_Planks.sbo`). Store objectIds,
  not file names, when persisting references.
- Shipped assets live under the game's resources: `sbo/blocks`, `sbo/items`,
  `sbo/models`, `sbe/Mobs`, `sbe/Clothing`, `sbe/PlayerCustomize`,
  `sbe/Particles`. An item SBO must never sit in `sbo/blocks` (it becomes a
  phantom block).
- SBO manifests carry Stonebreak game data in the `extensions` member
  `"stonebreak:gameplay"` (SBO 1.11; older files, including the shipped ones,
  keep the same sections as top-level fields): gameProperties (hardness, solid,
  material, requiredTier, stack size, category, atlas X/Y, numericId), crafting
  recipes, smelting, fuel, drops and the item `tool` / `weapon` sections. The
  render layer and transparency are the format's own top-level `rendering`. Block numericIds
  are unique (AIR 0 and WATER 8 are reserved); new items start at 1000.
