# SB_Player design (Stonebreak #462)

The rebuilt player character, designed in Blender before it goes to Open Mason.

| File | What |
|---|---|
| `SB_Player_design.blend` | The design file (Git LFS: run `git lfs pull` after cloning). |
| `sbp_build.py` | Body, rig (72 bones incl. fingers, 17-bone face + 3-bone tongue), sockets, hand poses, T pose, face poses, mouth. |
| `sbp_outfit.py` | The outfit: undershirt (tucked), trousers, travel boots, gloves, bracers, belt, jacket + collar, hair. |
| `export_gltf.py` | `export_player()` writes `export/SB_Player.glb` (gitignored) for Open Mason's File > Import: skin with all influences, `covered_*` groups as `_covered_*` attributes, actions as clips, modifiers applied except the armature and the covered-skin mask. |
| `vendor/SOURCE.txt` | Where the CC0 base mesh comes from. The bundle itself is not committed. |

## Rebuild

1. Download Blender Studio *Human Base Meshes* v1.4.1 (CC0, URL in `vendor/SOURCE.txt`) and unpack it to
   `vendor/human-base-meshes-bundle-v1.4.1/`.
2. Open `SB_Player_design.blend` in Blender (5.x). The scripts resolve their folder from the open file
   (`SBP_HERE` overrides).
3. Run the scripts from Blender's Python console or text editor (they are not add-ons): `sbp_build.py` for the
   body and rig, then `build_outfit()` from `sbp_outfit.py` for the clothes and hair.
4. Export for Open Mason: run `export_gltf.py` (or call `export_player()`), then File > Import the `.glb` in Open
   Mason. Last check (2026-11-27): 15 parts, 72 bones, up to 8 influences per vertex, 4 `covered_*` groups,
   3 clips (`SB_hand_fist`, `SB_hand_relaxed`, `SB_pose_T`), 62.9k triangles with the covered skin still in.

## Design decisions (user, 2026-11-27)

- **Style:** medieval fantasy, a realistic/stylized mix like FF8. The old metrics are kept: eyes at 1.628 m,
  height about 1.79 m.
- **Body:** the CC0 realistic male, slimmed with a lean pass (the face and head are untouched apart from uniform scale).
- **Hands:** close into fists in the walk and run clips.
- **Display pose:** the T pose (the reference pose). The A pose is the bind (rest) pose.
- **Outfit:** traveler's jacket, retopologized in the T pose with tailor seams (armholes, sleeve undersides, sides and
  shoulders) and UVs grained along the body.
- **Boots:** mid-calf leather boots with a turnover cuff, a welt sole with toe spring, a stacked heel and an ankle
  strap with an iron buckle.
- **Hair:** tousled side part on the character's left. A fused base volume carries crisp clumped locks, and the hair
  frames the ears without covering them.
- **Covered skin:** hidden by the `covered_*` vertex groups (future per-garment visibility groups). It is not deleted,
  so clothes can be swapped.
- **Budget:** about 54.5k rendered triangles. The face, hands and eyes are kept at full resolution.
