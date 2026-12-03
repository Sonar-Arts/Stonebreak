# Stonebreak UI content project

This folder is the game's UI content and, once opened in Open Mason, an editor project at the same time: the way a
Unity project's `Assets/` or an Unreal project's `Content/` is (decided 2026-12-03). There is one copy of every
screen and nothing to export. Only the content is tracked: the editor's project file `content.omp` holds per-user
state (camera, open documents) and is git-ignored, like the editor's own folders.

- `UI/` is the content root, laid out `<namespace>/<path><ext>`, and is packaged as `ui/content/UI/` on the game
  classpath (`GameUiAssets.RESOURCE_ROOT`):
  - screens: `UI/stonebreak/ui/screens/<id>.omui` (document id `stonebreak:ui/screens/<id>`). The game opens
    them by `<id>` (`ShippedDocuments`) and imports them at load, the way the editor's export would (`readScreen`).
  - shared assets the screens reference by id: components (`ui/components/*.omui`), SBT textures, images, sprite
    sheets, fonts (`fonts/`, licensed in `fonts/OFL.txt`).
- First time on a checkout: create the local project file in this folder (Open Mason hub "Create" with this folder,
  or MCP `project_create {name:"content", directory:"<checkout>/stonebreak-game/src/main/resources/ui/content",
  target:"stonebreak"}`). It must be named `content.omp` so the folder opens by path.
- Edit: open the project (`project_open` with this folder) and save. The editor's "Deploy to game"
  only runs the host check here, because the files are already the game's. `ui_export` still writes `.sbui`
  bundles into `Exports/` for resource packs and mods.
- Run: `DocumentScreenHost.open("<id>", ...)` opens a screen through `GameUiDocuments.openBound`, which refuses it
  (nothing shows) when its activation, asset or input gate fails. Open one in-game with `-Dstonebreak.uiscreen=<id>`.
- Check: `ShippedScreensTest` imports every screen and runs the game's activation and asset gates over it, as the
  editor's host check does.
- `content.omp`, `Scenes/`, `Backups/` and `Exports/` are the editor's: git-ignored, and kept out of the game jar
  (stonebreak-game `pom.xml`).
