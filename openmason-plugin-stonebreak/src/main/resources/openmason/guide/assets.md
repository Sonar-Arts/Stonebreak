# Asset lens (SBO/SBE eyeglass)

Read the game target's shipped assets straight from disk — no editor session, no
external scripts. All tools address assets by `objectId` (namespaced with the
target's namespace, e.g. `<ns>:oak_door`); the file name (Stonebreak:
`SB_Oak_Door` / `SB_Oak_Door.sbo`) and the id without namespace also resolve.
Paths are accepted only inside the target's resource tree; a project without a
game target has no assets here.

- `asset_list {query?, kind?, type?, limit?, offset?, refresh?}` — ranked
  search over every SBO (blocks/items/models) and SBE (all sbe/ folders).
- `asset_manifest {asset}` — full manifest (Stonebreak data decoded under `gameplay`: gameProperties, recipes, drops, tool,
  sounds) + states/variants inventory.
- `asset_mesh_summary {asset, state?, variant?}` — parts, counts, bounds,
  materials, attachment points.
- `asset_face_data {asset, part?, face_ids?, offset?, limit?}` — per-face
  winding loop, geometric normal/orientation, material + UV region.
  Paginated (32/page, max 128).
- `asset_texture_describe {asset, material?, rect?, ...}` — glyph grid of a
  material PNG or the flattened default OMT (multi-layer composite, never a
  single layer). Textures over 64px are downsampled unless rect is given.
- `asset_texture_export {asset, material?, out?, inline?}` — PNG into
  `~/.openmason/exports/<assetId>/`; never writes into game resources.
  `inline:true` returns the image for viewing.
- `asset_check_winding {asset, state?, variant?, part?}` — winding validator
  (inverted/degenerate/non-planar faces, face-id contract violations).
  Open/flat geometry (panes, sprite crosses) reports `indeterminate` —
  informational, not an error.
- `asset_open {asset, state?, variant?, timeout_seconds?}` — APPROVAL-GATED:
  the user must accept an in-tool dialog. Loads a COPY of the embedded model
  into the editor (the SBO/SBE file is never written; Save becomes Save As).
  The call blocks until answered; declines return
  `{opened:false, reason:"user_declined"|"timeout"|"busy"}` — do not retry a
  decline; ask the user what they prefer.

- `sbo_item_mesh {items?, dry_run?, merge?, depth?, alpha_threshold?}` — WRITES:
  extrudes item sprites into real 3D meshes (native sprite mesher; the voxel
  layout, so held grips still fit) and embeds them as `mesh.omo` (SBO 1.13,
  each state's sprite too). Omit `items` for every item SBO. One approval
  dialog for the batch; `dry_run:true` reports quads per sprite only. The game
  draws meshed items lit (sun, sky light, torches, shadows). A single sprite to
  an `.omo` without an SBO: `sprite_mesh`.

Read-only tools run off the UI thread and never require a loaded model. The
live-model counterparts are `model_describe` / `model_check_winding`; the
live session and the asset files can diverge after edits.
