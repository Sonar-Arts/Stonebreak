# Stonebreak UI migration ledger (#283)

Pinned to commit 2b4bcc91

Scope: every Stonebreak game screen, HUD element, dialog, tooltip, overlay, screen effect and reusable custom
renderer. Open Mason's own tool UI is out of scope (#282). **Every screen is migrated** (#297-#301), and #302 deleted
the legacy renderers, their rollback switch (`-Dstonebreak.ui.legacy`) and their live test captures. A screen is now
its shipped document, with the old screen class kept as its controller.

**Screens ship as source (2026-12-03).** Following the Unity/Unreal asset model, a screen is its `.omui` source at
`stonebreak-game/src/main/resources/ui/content/UI/stonebreak/ui/screens/<id>.omui`. That folder is the `UI/` content
root of the Open Mason project "Stonebreak UI" kept in that folder (`ui/content`; the content is tracked, the
per-user `content.omp` is git-ignored), which edits these very files. The game
imports a screen at load with the editor's own export, byte-identical to the former `ui/documents/<id>.sbui` (proved
for all 28). `ShippedScreensTest` runs the export and host gates over every screen. Rows below that say "shipped as
`ui/documents/<id>.sbui`" are the record of when each screen migrated; read them as the `.omui` above.

**Reading the rows after #302.** The `### row` sections still describe the legacy screens as they were (owners, input,
layout, timing, file:line references) at commit `6d3112f5`, the last commit with the legacy code. That is the record
of what each document reproduces; the summary table's owner column names the classes that exist now. Each screen's
legacy output survives as **frozen captures**: the baseline PNGs plus one `geometry.json` (rects, hit regions and
actions per case) in `stonebreak-game/src/test/resources/ui/fidelity/<screen>/`, recorded from the live legacy
renderers just before deletion (byte-identical to the committed PNGs). `ui.fidelity.FrozenCaptures.replay()` serves
them as the `MigrationGate` reference, so every gate still runs at its old rules. The `Legacy*Capture` /
`Legacy*BaselineTest` classes named in **Fixtures:** lines no longer exist; their case lists moved into the gate
tests or the screens' `*Fixtures` classes.

**Status** (summary table, checked by `UiMigrationLedgerCoverageTest`, #296):
- `not started`: inventoried only.
- `baselined`: committed pixel baselines of the legacy rendering exist. The row's `**Fidelity:**` line names them
  (`<screen>/<case id>` under `stonebreak-game/src/test/resources/ui/fidelity/`), and the test fails if one is missing.
- `in progress`: a document exists behind the per-screen switch; the baselines still hold (none left since #302).
- `migrated`: the legacy path is gone. Also needs a `**Gate:**` line naming the test class that runs
  `ui.fidelity.MigrationGate` for it (document vs the frozen legacy capture); the test checks that the class really
  uses `MigrationGate`. See [ui-fidelity.md](ui-fidelity.md).
- `blocked`: cannot proceed until something else lands. Needs a `**Blocked:**` line naming what (an issue `#nnn` or a
  missing capability).
- `retained-bridge`: decided to stay host code, drawn into documents through a host draw provider (or kept outside
  documents). Needs a `**Decision:**` line saying why and how it is bridged.
- `world-render` (#301): reviewed and classified as non-UI world rendering (3D world-pass geometry or a camera/screen
  effect of the world view), so it stays in the renderer and is out of the migration. Needs a `**Decision:**` line.
- `retired` (#301): the legacy code is deleted and nothing replaces it (no visual existed). Needs a `**Decision:**` line.
- `n/a`: not a legacy surface.

The coverage guard counts a class only when the summary table or a `### row` names it: a mention in the cross-cutting
notes, hard visuals or known gaps is not a row.

Paths are relative to `stonebreak-game/src/main/java/com/stonebreak/` unless they start with a module name.
Abbreviations:
- **FR**: `core/render/FrameRenderer.java`
- **MIR**: `input/MenuInputRouter.java`
- **IH**: `input/InputHandler.java`
- **UMR**: `input/UiMouseRouter.java`
- **UTK**: `input/UiToggleKeyHandler.java`
- **GSC**: `core/state/GameStateController.java`
- **GL**: `core/loop/GameLoop.java`
- **GS**: `core/screens/GameScreens.java`
- **OR**: `rendering/UI/components/OverlayRenderer.java`
- **SUB**: `rendering/UI/backend/skija/SkijaUIBackend.java`
- **SC**: `rendering/UI/backend/skija/SkiaContext.java`
- **C1/C2**: the Focus battle clocks, defined in [Cross-cutting facts](#cross-cutting-facts).

## Cross-cutting facts

These apply to every row unless the row says otherwise.

**Frame loop**
- Order per frame (`core/Main.java:170-189`):
  1. `glfwPollEvents`, which fires every input callback
  2. `Game.update()`, the tick
  3. `MIR.pollActiveScreen()`
  4. `FR.renderFrame()`
  5. dev hooks
  6. swap
- `Game` delta time is a `System.nanoTime` difference clamped to 0.1 s (`core/Game.java:274-284`).
- `getTotalTimeElapsed` accumulates that delta in every state, paused or not.

**Render order per state (FR)**
- Each shell state draws exactly one screen (FR:91-131).
- FOCUS_BATTLE goes to `renderFocusBattle` (FR:132, 174-196).
- Every other state uses `renderInGame` (FR:141-167):
  1. world
  2. underwater, dodge and droplet effects (FR:158)
  3. `renderGameUI` (FR:290-314): crosshair, hotbar/inventory/character, chat in `HUD_STATES` (FR:64-66); world-space HUD only in PLAYING (FR:301-303); recipe book; pause menu
  4. `renderFullscreenMenus`: workbench, furnace (FR:408-421)
  5. `OR.renderOverlay`: tooltips, dragged items (FR:162)
  6. `renderModalMenus`: pause menu again plus depth curtain, statistics, glossary, death (FR:424-451)
  7. `FocusBattle.afterFieldFrame`
- `renderDebugOverlay` (F3) runs last in **every** state (FR:136, 453-464).
- PAUSED, STATISTICS and GLOSSARY with a live battle draw the battle frame instead (FR:144-147).

**Backend**
- One shared `SkijaUIBackend` (`rendering/Renderer.java:137`).
- `SkiaContext` wraps the default framebuffer 0 with 8 stencil bits, BOTTOM_LEFT origin and sRGB colour space (SC:47-60).
- Every outermost `beginFrame`/`endFrame` pair does `resetAll` + `flushAndSubmit` + `restoreGLDefaults` (SC:65-135). `restoreGLDefaults` unbinds samplers and 2D textures on 16 units, disables depth/scissor/stencil/cull and enables SRC_ALPHA blending.
- Brackets nest by depth counter (SUB:74-95). `pixelRatio` is ignored and every caller passes 1.0.

**Text**
- One typeface, `/fonts/Minecraft.ttf` (SUB:40), served through per-MasonryUI `MFonts` caches (`rendering/UI/masonryUI/MFonts.java`).
- The font has no em-dash or U+2022 bullet glyph (they render as tofu).
- `MGlyphs` folds some glyphs to ASCII.

**Scaling**
- The only global scale is `Settings.uiScale`, clamped 0.5–2.0 (`config/Settings.java:90,475-476`). Each row says whether it honours it.
- There is no DPI or content-scale handling.
- The cursor is converted from window coordinates to framebuffer pixels (`core/window/GameWindow.java:237-264`). All layout is in framebuffer pixels.

**Input**
- **Keyboard and mouse only. There is no controller or gamepad support**: no `glfwGetGamepad`, `glfwJoystick*` or `GLFW_GAMEPAD` anywhere in game or engine main. (At the pinned commit. Since #288, UI *documents* get controllers, remappable bindings and one routing model through `ui.runtime.GameUiInput`, which MIR consults before every legacy screen; legacy screens are unchanged. See [ui-input.md](ui-input.md) §10.)
- Keys are hard-coded GLFW constants. There is no keybinding system.
- Callbacks route through MIR (`onKey`:39, `onCharacter`:58, `onMouseButton`:83, `onMouseMove`:127, `onScroll`:166). Unconsumed events fall through to IH.
- In-game states are polled through `MIR.pollInGame` (:222) → `IH.handleInput` (IH:73-133).
- STATISTICS and GLOSSARY are **not polled** (MIR:194-220 has no case for them).

**Cursor capture**
- `input/MouseCaptureManager.java:55-89`: the cursor is captured only in PLAYING with chat closed and no death menu. Every other state shows the cursor.

**Sound**
- No UI element plays a click or SFX.
- Exceptions:
  - the intro sonar ping (row `startup-intro`)
  - `MusicManager` scenes: MENU in the menu states, BATTLE while a Focus battle is active (GL:33-42, 87-100)

**Lifecycle**
- GS builds the shell screens once (GS:75-94) and the per-world screens on world entry (GS:100-129).
- `GameShutdown` disposes only pause, statistics, glossary and focus battle (`core/lifecycle/GameShutdown.java:44-53`). Every other screen and HUD MasonryUI/MFonts instance is never disposed. The per-world ones leak on each world load.

**Shared animation library**
- `ui/startupIntro/tween/*` (EasingType, EasingFunctions, TweenEngine) lives inside a screen package.
- It is also used by MainMenuStage, `masonryUI` (MBanner, MGauge, MPipRow, MPromptStrip, MResultCard), focusBattle and the battle camera.

**Item sprites in slots (decided, #330)**
- An SBO item sprite in any slot (hotbar, inventory, workbench, furnace, recipe book, dragged item, document
  `ItemSlot`/`ItemIcon`) is drawn **with its alpha**, from the one shared image `MTextureRegistry.getForSboItem(type, state)`
  (straight alpha, composited by `OmtCompositor`). The slot shows through transparent pixels.
- Until #330 the legacy screens drew it through `ItemIconRenderer`'s own copy flagged `ColorAlphaType.OPAQUE`, so
  transparent pixels came out black. That was a porting accident, not a design: the NanoVG version uploaded the sprite with
  `nvgCreateImageRGBA` (alpha), and the Skia port (3da7c4a8) switched it to OPAQUE. #330 points `ItemIconRenderer` at the
  shared image, so the legacy screens already follow the rule.
- Gates (#298 furnace, #300 inventory/hotbar): SBO sprite rects are compared like any other pixel, legacy vs document, since
  both draw the same image. Do not copy the opaque look. 3D block icons are still GL (Hard visuals #2) and stay out of the
  CPU-raster baselines.
- Pinned by `rendering/UI/menus/ItemSlotSpriteAlphaTest` (legacy path draws the hotbar's image; it is never OPAQUE; every
  transparent pixel shows the backdrop).

**Focus battle clocks**
- **C1** is real battle time: dt clamped to 1/15 s in `FocusBattle.step` (`battle/stage/FocusBattle.java:51,442`). It drives the swirl, camera and `screen.update(dt)` (:446, 458, 463).
- **C2** is simulated time: `sim.update(dt*camera.timeScale())` (:456-457). Slow-motion beats run at 0.4–0.5×.
- The HUD never advances state in `render()` (enforced by `TimedInputLayersTest.paintingNeverAdvancesAnything`).

## Summary table

| id | kind | owner | lifecycle | status |
|---|---|---|---|---|
| startup-intro | screen | `ui.startupIntro.SonarArtsIntroScreen` | shell-persistent | retired |
| main-menu | screen | `ui.MainMenu` | shell-persistent | migrated |
| world-select | screen | `ui.worldSelect.WorldSelectScreen` | shell-persistent | migrated |
| world-select-info-card | tooltip | `ui.worldSelect.WorldSelectScreen` (card state in `managers.WorldStateManager`) | shell-persistent | migrated |
| world-select-delete-confirm | dialog | `ui.worldSelect.WorldSelectScreen` | shell-persistent | migrated |
| world-select-create-dialog | dialog | `ui.worldSelect.WorldSelectScreen` (deleted) | shell-persistent (unreachable) | retired |
| character-creation | screen | `ui.characterCreation.CharacterCreationScreen` | shell-persistent | migrated |
| terrain-mapper | screen | `ui.terrainMapper.TerrainMapperScreen` | shell-persistent | migrated |
| model-setup | screen | `ui.modelSetup.ModelSetupScreen` (Daedalus) | shell-persistent | migrated |
| loading-screen | screen | `ui.LoadingScreen` | shell-persistent | migrated |
| settings | overlay sheet | `ui.settingsMenu.SettingsMenu` + `ui.settingsMenu.SettingsOverlay` | shell-persistent | migrated |
| settings-ui-scale-confirm | dialog | `ui.settingsMenu.SettingsMenu` | shell-persistent | migrated |
| settings-dropdown-overlay | overlay | `rendering.UI.masonryUI.MDropdown` via `SettingsMenu` | shell-persistent | migrated |
| multiplayer-menu | screen | `multiplayer.sbui` + `GameUiHost` (`stonebreak:screen.multiplayer.*`) | shell-persistent | migrated |
| host-world | screen | `ui.multiplayerMenu.HostWorldScreen` | shell-persistent | migrated |
| join-world | screen | `ui.multiplayerMenu.JoinWorldScreen` | shell-persistent | migrated |
| pause-menu-offline | dialog | `ui.PauseMenu` + `ui.pauseMenu.PauseDocument` | shell-persistent | migrated |
| pause-menu-online | dialog | `ui.PauseMenu` + `ui.pauseMenu.PauseDocument` (Resync variant) | shell-persistent | migrated |
| pause-menu-over-battle | dialog | `ui.PauseMenu` + `ui.pauseMenu.PauseDocument`, painted by `FR.renderFocusBattle` | shell-persistent | migrated |
| death-menu | dialog | `ui.DeathMenu` | shell-persistent | migrated |
| save-changes | dialog | `ui.saveChanges.SaveChangesDialog` (Daedalus) | shell-persistent | migrated |
| statistics | screen | `ui.statisticsScreen.StatisticsScreen` | shell-persistent | migrated |
| glossary | screen | `ui.glossaryScreen.GlossaryScreen` | shell-persistent | migrated |
| inventory | screen | `ui.inventoryScreen.InventoryScreen` | per-world | migrated |
| inventory-tooltip | tooltip | `ui.inventoryScreen.InventoryScreen` (the document router tooltip) | per-world, per-frame | migrated |
| dragged-item-layer | overlay | the inventory/workbench/furnace documents (cursor layer) | per-frame immediate | migrated |
| workbench | screen | `ui.workbench.WorkbenchScreen` | per-world | migrated |
| furnace | screen | `ui.furnace.FurnaceScreen` | per-world | migrated |
| chest | screen | `ui.chest.ChestScreen` (document-native: `chest.sbui` from the start, no legacy renderer) | per-world | n/a |
| runes | screen | `ui.runes.RuneScreen` (document-native: `runes.omui` from the start, no legacy renderer) | per-world | n/a |
| recipe-book | overlay | `ui.recipeScreen.RecipeScreen` | per-world | migrated |
| recipe-book-tooltip | tooltip | `ui.recipeScreen.RecipeScreen` (the document router tooltip) | per-world | migrated |
| character-sheet | screen | `ui.characterScreen.CharacterScreen` | per-world | migrated |
| hotbar | hud | `ui.HotbarScreen` + `ui.runtime.contracts.HudContracts` | per-world (via InventoryScreen) | migrated |
| hud-health-hearts | hud | `ui.hotbar.core.HealthHeartsLayout` + `HudContracts` | per-frame immediate | migrated |
| hud-stamina-mana | hud | `ui.runtime.contracts.HudContracts` | per-frame immediate | migrated |
| hud-class-gauge | hud | `rendering.UI.components.hotbar.{Rage,Quarry,Resonance,Doubt,Momentum}Gauge` + `GaugePanel` | per-frame immediate | migrated |
| hud-dodge-indicator | hud | `ui.runtime.contracts.HudContracts` | per-frame immediate | migrated |
| hotbar-item-tooltip | tooltip | `ui.HotbarScreen` + `HudContracts` | per-world | migrated |
| crosshair | hud | `ui.crosshair.Crosshair` + `ui.crosshair.CrosshairSettings` | process-persistent | migrated |
| chat | hud | `ui.chat.ChatSystem` + `ui.chat.ChatDocument` | process-persistent | migrated |
| chat-emoji-picker | dialog | `ui.chat.emoji.ChatEmojiSystem` + `ui.chat.ChatDocument` | process-persistent | migrated |
| debug-overlay | overlay | `ui.DebugOverlay` + `ui.debug.*` | process-persistent | migrated |
| dev-document-overlay | overlay | `ui.runtime.DevDocumentOverlay` (dev only, `-Dstonebreak.uidoc`; a document host, not a legacy screen, #287) | process-persistent | n/a |
| debug-world-wireframes | custom-renderer | `ui.debug.MobPathWireframeDrawer`, `rendering.UI.rendering.DebugRenderer`, `rendering.emitters.SoundEmitterRenderer` | process-persistent | world-render |
| world-damage-numbers | hud | `ui.worldHud.DamageNumbers` | singleton | migrated |
| world-quarry-markers | hud | `ui.worldHud.QuarryMarkers` | singleton | migrated |
| world-doubt-markers | hud | `ui.worldHud.DoubtMarkers` | singleton | migrated |
| world-enemy-awareness | hud | `ui.worldHud.AwarenessMarkers` | singleton | migrated |
| world-player-nametags | hud | `ui.worldHud.NameTags` | singleton | migrated |
| stealth-hud | hud | `ui.worldHud.StealthHud` | singleton | migrated |
| world-revealed-outline | custom-renderer | `rendering.gameWorld.effects.WorldEffectsRenderer` | process-persistent | world-render |
| effect-underwater-tint | effect | `rendering.UI.components.UnderwaterOverlayRenderer` | process-persistent | world-render |
| effect-dodge-vignette | effect | `rendering.UI.components.DodgeInvincibilityOverlay` | process-persistent | world-render |
| effect-stealth-vignette | effect | `rendering.UI.components.StealthVignetteOverlay` | process-persistent | world-render |
| effect-screen-droplets | effect | `rendering.UI.components.ScreenDropletOverlay` | process-persistent | world-render |
| effect-pause-depth-curtain | effect | `rendering.pipeline.DepthCurtainRenderer` | process-persistent | world-render |
| battle-hud | screen | `ui.focusBattle.FocusBattleScreen` + `BattleHudLayers` + `BattleHudDocument` | shell-persistent, bound per encounter | migrated |
| battle-command-window | hud | `ui.focusBattle.elements.CommandWindow` + `BattleMenuState` | per-encounter | migrated |
| battle-party-status | hud | `ui.focusBattle.elements.PartyStatusWindow` + `StatusChips` | per-encounter | migrated |
| battle-help-strip | hud | `ui.focusBattle.BattleHelpText` (document text) | per-encounter | migrated |
| battle-enemy-plate | hud | `ui.focusBattle.elements.EnemyPlate` (MCastBar) | per-encounter | migrated |
| battle-mode-tag | hud | `ui.focusBattle.BattleHudLayers` (MBadge) | per-encounter | migrated |
| battle-action-banner | overlay | `ui.focusBattle.elements.ActionBanner` | per-encounter | migrated |
| battle-target-cursor | overlay | `ui.focusBattle.elements.TargetCursor` | per-encounter | migrated |
| battle-floaters | overlay | `ui.focusBattle.elements.BattleFloaters` | per-encounter | migrated |
| battle-timing-ring | overlay | `ui.focusBattle.timed.TimingRingOverlay` | per-encounter | migrated |
| battle-parry-overlay | overlay | `ui.focusBattle.timed.ParryOverlay` | per-encounter | migrated |
| battle-combo-strip | overlay | `ui.focusBattle.timed.ComboStripOverlay` | per-encounter | migrated |
| battle-screen-fx | effect | `ui.focusBattle.timed.ScreenFxLayer` (MScreenFx) | per-encounter | migrated |
| battle-encounter-card | effect | `ui.focusBattle.elements.EncounterTransition` | per-encounter | migrated |
| battle-encounter-swirl | effect | `ui.focusBattle.intro.EncounterSwirl` + `FrameGrab` | per-FocusBattle | world-render |
| battle-result-panel | dialog | `ui.focusBattle.elements.ResultPanel` (MResultCard) | per-encounter | migrated |
| skija-ui-backend | custom-renderer | `rendering.UI.backend.skija.SkijaUIBackend` + `SkiaContext` | process-persistent | retained-bridge |
| masonry-ui-kit | custom-renderer | `rendering.UI.masonryUI.*` (MasonryUI, MPainter, MStyle, M* widgets) | per-screen instances | retained-bridge |
| mtexture-registry | custom-renderer | `rendering.UI.masonryUI.textures.MTextureRegistry` / `MTexture` | process-static | retained-bridge |
| block-icon-renderer | custom-renderer | `rendering.UI.menus.BlockIconRenderer` | process-persistent | retained-bridge |
| item-icon-renderer | custom-renderer | `rendering.UI.menus.ItemIconRenderer` (deleted) | process-persistent | retired |
| entity-preview-renderer | custom-renderer | `rendering.models.entities.EntityRenderer#renderPlayerPreview/renderEntityPreview` | process-persistent | retained-bridge |
| tab-strip-layout | custom-renderer | `ui.TabStripLayout` | static | retained-bridge |
| ability-icon-cache | custom-renderer | `rpg.classes.AbilityIconCache` | process-static | retained-bridge |
| opengl-quad-renderer | custom-renderer | `rendering.UI.components.OpenGLQuadRenderer` + `UIQuadRenderer` (pause curtain and flat item icons only) | process-persistent | retained-bridge |
| legacy-stb-font | custom-renderer | `ui.Font` | process-persistent (unused draw path) | retired |

Row count: 77. By kind: screen 17, hud 18, custom-renderer 12, overlay 10, dialog 9, effect 7, tooltip 4.

## Hard visuals

These are never to be dropped. Each needs a host-code draw provider, a native slot, or exact-replica proof.

1. **Raw-GL 3D model previews after the Skija flush**, composited straight onto the default framebuffer with no FBO, so nothing can draw over them:
   - character creation, the player model (`ui/characterCreation/renderers/SkijaCharacterCreationRenderer.java:195-260`)
   - the character sheet Overview tab (`ui/characterScreen/CharacterRenderCoordinator.java:407-466`)
   - glossary mobs with an animated "Idle" clip (`ui/glossaryScreen/SkijaGlossaryRenderer.java:478-534`)

   All three orbit on `getTotalTimeElapsed()*0.6` and restore GL state only partially.
2. **3D block icons in item slots** (`rendering/UI/menus/BlockIconRenderer.java:141-405`): per-slot viewport, scissor and depth clear in the shared world depth buffer, the world shader, and hard-coded blending for leaves. They interleave with Skija in three phases (Skija → GL → Skija for counts) in the hotbar, inventory, workbench, furnace and recipe book.
3. **SBO sprite icons** and SBT/OMT composited images. Since #330 every slot draws the same `MTextureRegistry` image with alpha (see Cross-cutting facts, "Item sprites in slots"); before that the screens used an OPAQUE `ItemIconRenderer` copy built by `SpriteVoxelizer`.
4. **Battle timed-input overlays** (ring, parry brackets, combo timer, cast-bar window). What the player sees is exactly what is graded on the C2 clock. **Never interpolate or extrapolate them from a render clock.**
5. **Battle HUD events are consumed per tick by identity** (`FocusBattleScreen.java:205-210`, `timed/TimedInputState.java:132-140`). Decoupling HUD updates from `sim.update` 1:1 silently drops floaters, flashes, shakes and the end-of-battle hold.
6. **Encounter swirl**: a synchronous back-buffer `glReadPixels` freeze-frame plus a runtime SkSL shader (10 taps per pixel, compiled on its first paint), handing off white-to-white to the name card. See `ui/focusBattle/intro/*`.
7. **Main-menu shockwave reveal**: a DIFFERENCE clip path over a 64-gon, screen shake with overscan, a drop-shadow `ImageFilter`, and a pixel-art space scene baked at 216 px tall and upscaled (`ui/mainMenu/SkijaMainMenuRenderer.java:95-294`, `SpaceBackgroundRenderer.java:81-279`).
8. **Startup intro**: a fully procedural scanline-primitive ocean, sonar rings and submarine, plus a logo reveal tied to the ring radius (`ui/startupIntro/render/*`).
9. **Furnace crucible art**: a heat-ramp disk, lava clipped to a 36-gon, bézier flames, progress arcs, and animation on a `System.nanoTime` epoch (`ui/furnace/renderers/FurnaceRenderCoordinator.java:213-476`).
10. **Legacy immediate-mode GL screen effects** (underwater, dodge vignette, droplets): `glPushAttrib`/`glBegin`/`GL_POINTS` with `POINT_SMOOTH`. These require a compatibility profile.
11. **Terrain mapper live noise preview**: a raster image rebuilt from noise sampling, blocking the render thread (`ui/terrainMapper/managers/TerrainPreviewCache.java:92-130`).
12. **Animated GIF emoji** decoded with ImageIO and animated on the wall clock (`ui/chat/emoji/GifAnimationCache.java`).
13. **Field pause menu drawn twice per frame**. The stacked 0x78 scrims give about 72 % darkness, against about 47 % over a battle. A faithful port must reproduce the darker field pause on purpose.
14. **DOT/PLUS_DOT crosshair with outline renders inverted**: black fill, coloured ring (`rendering/UI/components/MCrosshairRenderer.java:99-107,187-203`).

## Rows

### startup-intro
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.startupIntro.SonarArtsIntroScreen` (now the film player).
- **History:** the procedural intro (scanline ocean, sonar rings, 2D submarine, retro logo PNG, `StartupSonar.wav`; the
  #301 document with providers `stonebreak:intro-ocean` / `stonebreak:intro-sonar` and its 0-px gate
  `IntroDocumentGateTest` over the frozen `intro/*` captures) was migrated in #301 and its legacy renderer removed in #302.
- **Decision:** (2026-11-29, user) retired: the procedural intro, its `IntroScene`/`IntroConfig`/painters/entities/tweens,
  `IntroSceneProvider`, `StartupSonar.wav`, the gate and its frozen captures were deleted. Instead the intro is a
  pre-rendered film: `intro/sonar_arts_intro.mpg` (MPEG-1, 1920x1080, 24 fps, 17 s; rendered in Blender, sources in
  `~/Videos/Sonar Arts Logo/`) decoded natively by the engine's Cenda video module (`cmv_*`, Java
  `com.openmason.engine.video.CendaVideo`) and `intro/sonar_arts_intro.ogg` on the music bus, one wall clock for both
  (`ui.startupIntro.IntroVideo`). The document `ui/documents/intro.sbui` is one full-window `stonebreak:intro-video`
  provider (aspect-fit over black) plus the same skip input (Esc/Space/Enter key-down, left press); contract
  `stonebreak:screen.intro` 2 (`time`, `duration`, `phase`). Without the decoder or the film the intro is skipped (logged).
  Nothing to gate against: there is no legacy picture left; `IntroDocumentTest` covers activation, skip and the clock.
### main-menu
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.MainMenu` with `ui.mainMenu.{MainMenuStage, SkijaMainMenuRenderer, SpaceBackgroundRenderer, SplashTextManager}`.
  - Created at GS:82, never disposed.
  - Entering MAIN_MENU runs `refreshSplashText` + `resetTitleAnimation` (GSC:78-82). It also shuts down FocusBattle, the MultiplayerSession, chat and cheats (GSC:60-62, 97-110).
- **Entry:** intro end; Back from WorldSelect, Settings (previous state MAIN_MENU), Multiplayer and Character creation (join mode); client build failure; network disconnect.
- **Exits:**
  - WORLD_SELECT, MULTIPLAYER_MENU
  - SETTINGS via `setPreviousState(MAIN_MENU)`
  - Quit → `System.exit(0)` (`MainMenu.java:109-125`), which bypasses cleanup and the settings save
- **Input (existing):**
  - Polled Up/W, Down/S and Enter, **level-triggered with no edge detection** (:39-60), so holding a key repeats every frame.
  - Mouse move sets the hovered button or −1, which wipes keyboard focus (:62-64).
  - Left click (:66-82): on the logo it drives an easter egg (shake, then slam and reveal the space scene); on a button it executes it.
  - No Esc, scroll or text.
- **Assets:** backend logo, `Dirt.png`, `Minecraft.ttf`, `ui/mainMenu/splash_text.json` (32 entries, four classloader fallbacks, `SplashTextManager.java:37-103`).
- **Bindings:** uiScale, splash list.
- **Layout:**
  - Centered × uiScale: 400×40 buttons at a 50 px pitch; logo 140·s tall, 120·s above centre (`SkijaMainMenuRenderer.java:32-36,69-128`).
  - The hit-test duplicates these constants (`MainMenu.java:88-102`). Only the logo rect is shared.
- **Time:** three clocks.
  - `MainMenuStage` uses `Game.getDeltaTime()` inside render (`MainMenu.java:129`).
  - The splash pulse uses `System.currentTimeMillis` (renderer :271).
  - Sparkles use `getTotalTimeElapsed` (:239-242).
- **Sound:** menu music only.
- **Custom draw:** see Hard visuals #7. The splash text is rotated −15° with four shadow layers. The dirt-tile background is copy-pasted into world-select, settings and multiplayer.
- **Fixtures:** `ui/MainMenuTest` has 4 tests, hit-test maths only.
- **Performance:** the drop-shadow `ImageFilter` and the 64-gon path are allocated every frame. The space bake is cached per size.
- **Fixtures:** `ui/fidelity/LegacyMainMenuBaselineTest` + `LegacyMainMenuCapture` (#299): pinned splash and space clock,
  the stage driven in fixed 1/60 s steps through the easter egg (`shake`, `reveal`, `space`), the renderer's layout sink.
- **Fidelity:** `main-menu/main-menu-live_1920x1080_s1` `main-menu/main-menu-live_1280x720_s0_75` `main-menu/main-menu-live_3840x2160_s2` `main-menu/main-menu-live_1921x1081_s1_25` `main-menu/main-menu-loading_1920x1080_s1` `main-menu/main-menu-static_1920x1080_s1` `main-menu/main-menu-live-hover-singleplayer_1920x1080_s1` `main-menu/main-menu-live-hover-quit_1920x1080_s1` `main-menu/main-menu-live-resume_1920x1080_s1` `main-menu/main-menu-live-resume-exit_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/main_menu.sbui` + `menu_button` and the shared logo image
  ("Stonebreak Menus": `UI/stonebreak/ui/screens/main_menu.omui`). A state screen (`runtime.screens.StateScreens`);
  `ui.mainMenu.MainMenuDocument` advances the stage where the legacy `render` did and lets the host publish before it
  paints. The scene (dirt, space, reveal, shockwave rings: Hard visual 7) is the Skia provider `stonebreak:menu-stage`
  over the game's stage, drawn by `ui.mainMenu.MainMenuBackdrop`, which the legacy renderer now also uses (the dirt
  tile comes from `stonebreak:dirt-backdrop`'s painter). Contract `stonebreak:screen.main-menu` 1
  (`runtime.contracts.MainMenuContracts`): root `mainMenu` (splash, its beat, the title's and the screen's motion in
  device px, the splash pivot the legacy rect math gives) and `.singleplayer`, `.multiplayer`, `.settings`, `.quit`,
  `.title`. The logo is sized by `aspect-ratio` in a centred row, so its rect is the legacy float arithmetic.
  While the document shows, the legacy menu gets no input (`MenuInputRouter.documentShowing`). New vs legacy:
  keyboard focus (Tab, arrows, Enter) instead of the level-triggered Up/W/Down/S/Enter poll (W/S are not mapped);
  during the shake, buttons are hit where they are drawn. Legacy renderer removed in #302.
- **Redesign (2026-11-07, live-world main menu):** the menu was redesigned after its migration, JC3-style: a live
  world behind it (`ui.mainMenu.showcase.MenuShowcase`: a quiet `SHOWCASE` session — integrated server on an
  ephemeral, never-saved world of the pinned seed in `resources/menu/showcase.json` — flown by `ShowcaseDirector`, one
  continuous looping drone orbit; while its world loads the menu shows "Loading main menu" with the logo and a
  progress bar, as the world loading screen, max 10 s, then fades in with the world) and a left
  column (logo, `menu_entry` lines with an accent bar on hover/focus, splash bottom-left, seed line bottom-right) over
  a left scrim. The dirt/space stage, the logo-click easter egg, `MainMenuStage`, `MainMenuBackdrop`,
  `SpaceBackgroundRenderer` and the `stonebreak:menu-stage` provider were removed. Contract
  `stonebreak:screen.main-menu` 2: `splash`, `fade` (the black veil), `reveal` (the menu's opacity), `staticBackdrop`
  (dirt when the live backdrop is off or failed — setting `liveMenuBackground`), `seedLine`; actions `.singleplayer`,
  `.multiplayer`, `.settings`, `.quit`. Sources: "Stonebreak Menus" `screens/main_menu.omui` +
  `components/menu_entry.omui` + `images/menu_scrim.png` (builder `Dev Working/ui-builders-menu/`).
- **Resume (2026-11-08):** with a saved world, the backdrop is the player's **last-played world** (by `metadata.json`'s
  `lastPlayed`; the world list now reads it too) in a held `PREVIEW` session — `ServerLevel.createAndLoad(…, preview)`
  streams but never simulates (no water/growth/mobs/spawner/day clock/weather tick, `IntegratedServer.previewTick`) and
  its `SaveService` writes nothing (`suspendWrites`) — the camera orbiting the player. The seed showcase remains for
  no saved world. Contract `stonebreak:screen.main-menu` 3 adds `canResume` (shows the RESUME entry, first) and `exit`
  (Resume's slide-off, 0..1: column, scrim and splash slide left, the seed line right, each fading) and the
  `.resume` action, appended to the choices so earlier indices hold. Resume (`MenuShowcase.resume`) flies the camera
  into the player's eye (`ResumeTransition`) and promotes the session to `SINGLEPLAYER` in place
  (`MultiplayerSession.promotePreview`: the server adopts the client's drifted weather clock, resumes writes and
  autosave); with no preview on screen it loads the world the ordinary way. Edited through the `UiArchiveTool`
  round trip (the "Stonebreak Menus" source was not on disk): re-export from the source must carry these changes.
- **Decision:** the redesign has no legacy reference, so its baselines were recorded once from the reviewed document
  (`MainMenuDocumentGateTest.refreezeTheBaselines`, opt-in) and lock it from then on; the legacy captures above
  describe the menu before it.
- **Gate:** `ui.fidelity.MainMenuDocumentGateTest`: revealed over the live world at the standard viewports, the
  "Loading main menu" wait (the world loading screen's look, at 40 %), the static backdrop, two hovered entries, and the
  RESUME entry shown and a fifth slid off, all at `EXACT` (0 px) with the same hit regions and actions;
  keyboard (Tab, Down, Enter) and click script; with a world to resume, Tab focuses RESUME first.

### world-select
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.worldSelect.WorldSelectScreen` with `managers.{WorldStateManager, WorldDiscoveryManager, WorldStatsService, WorldBackupService}`, `handlers.{WorldActionHandler, WorldInputHandler, WorldMouseHandler}`, `renderers.SkijaWorldSelectRenderer`, `WorldSelectLayout` and `SectionBounds`.
  - Created at GS:88. The constructor and every WORLD_SELECT entry call `refreshWorlds()` (GSC:84-86).
  - State resets only on Back or after a world load (:243-256).
  - Daemon executors `world-size-scanner` and `world-backup` are never shut down (`dispose` :166-170 is dead).
- **Entry:** main menu Singleplayer; Character creation "World Select"; Terrain mapper Back/Esc.
- **Exits:**
  - Back/Esc → MAIN_MENU
  - Play → `MultiplayerSession.startSingleplayer` (`WorldActionHandler.java:92`)
  - Create → resets character creation and goes to CHARACTER_CREATION (:110-115)
- **Input (existing):**
  - Polled, edge-detected: Up/W, Down/S, Enter/Space (load the selection, or go to creation when there are no worlds) and Esc (`WorldInputHandler.java:35-155`).
  - **N** goes to creation and is **not** edge-detected (:125-127).
  - Key callback: DELETE removes the last character; Ctrl+V pastes (`MClipboard`), dialog only (:201-224).
  - Char callback goes to the dialog fields only. MIR `onCharacter` and IH:224-227 both route it.
  - Mouse: hover on rows, buttons and the card. Left press selects a row (no double-click) or presses Play/Create/Delete/Back (`WorldMouseHandler.java:105-163`).
  - Wheel: one row per tick anywhere (MIR:171).
- **Assets:** `Dirt.png`, font.
- **Bindings:**
  - The worlds root is sorted by `lastPlayed`.
  - `world.json` sits behind a 5 s cache keyed by one global timestamp (`WorldDiscoveryManager.java:29,42-145`).
  - Size and chunk scans and backup status run on executors.
- **Actions:** load, delete (recursive `Files.walk`), open folder, zip backup.
- **Layout:**
  - `WorldSelectLayout` multiplies its constants by uiScale: 8 rows × 56, a 720 px list, 170×44 buttons.
  - The renderer mixes in unscaled offsets for text 18/26/46, a 6 px scrollbar and a +7 baseline (renderer :232-324).
  - `config/WorldSelectConfig` is dead.
- **Time:** caret blink uses `currentTimeMillis` (renderer :569-575).
- **Sound:** menu music.
- **Custom draw:** none beyond Masonry painters.
- **Fixtures:** `WorldStateManagerTest`, `WorldInfoCardStateTest`, `WorldBackupServiceTest`, `WorldStatsServiceTest`, `SectionBoundsTest` (logic only). No render or input tests.
- **Performance:** `getWorldList()` copies the list several times per frame. Per-row `String.format` and `getWorldData` run every frame and hit the disk when the 5 s cache lapses.
- **Fixtures (#299):** `ui/fidelity/LegacyWorldSelectBaselineTest` + `LegacyWorldSelectCapture` over
  `WorldSelectFixtures` (worlds, sizes, stats and backup states from memory through the new
  `WorldSelectScreen(backend, discovery, backups)` seam; dates away from today). The legacy renderer reports its parts
  to a layout sink and now draws the shared `DirtBackdropProvider.paint` backdrop (it read the backend's dirt image).
- **Fidelity:** `world-select/world-select-worlds_1920x1080_s1` `world-select/world-select-worlds_1280x720_s0_75` `world-select/world-select-worlds_3840x2160_s2` `world-select/world-select-worlds_1921x1081_s1_25` `world-select/world-select-many-card7_1920x1080_s1` `world-select/world-select-many-card7_1280x720_s0_75` `world-select/world-select-many-card7_3840x2160_s2` `world-select/world-select-many-card7_1921x1081_s1_25` `world-select/world-select-worlds-hover-row1_1920x1080_s1` `world-select/world-select-worlds-hover-play_1920x1080_s1` `world-select/world-select-worlds-hover-delete_1920x1080_s1` `world-select/world-select-worlds-hover-create_1920x1080_s1` `world-select/world-select-worlds-hover-back_1920x1080_s1` `world-select/world-select-empty_1920x1080_s1` `world-select/world-select-empty-hover-play_1920x1080_s1` `world-select/world-select-many_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/world_select.sbui` + the new shared component
  `house_button` (stone button, house text colours, `disabled`/`small` instance classes; "Stonebreak Menus":
  `UI/stonebreak/ui/screens/world_select.omui`). A state screen (`runtime.screens.StateScreens`, WORLD_SELECT). Contract
  `stonebreak:screen.world-select` 1 (`runtime.contracts.WorldSelectContracts`): root `worldSelect` (the visible page of
  rows with name/meta/size/selected/hovered, `empty`, `hasSelection`, the scrollbar thumb, the info card, the delete
  confirmation; the legacy geometry the layout computes from the window, `titleY`/`subtitleY`/`panelY`/card x-y/thumb,
  in device px from `WorldSelectLayout`) and actions `.select`, `.hover`, `.hover-card`, `.wheel`, `.move`, `.activate`,
  `.play`, `.create`, `.delete`, `.confirm-delete`, `.cancel-delete`, `.back`, `.open-folder`, `.backup`, all through
  `WorldSelectScreen` (new document-facing methods applying the legacy handlers' rules). The document reports where the
  pointer rests (row enter/leave, card enter) so the host's card state machine keeps the 350/220 ms delays; the host
  ticks it once per frame. Keys and the wheel go through the code-behind's `on_input` with the legacy mapping
  (Up/W, Down/S, Enter/Space, N, Esc; Enter/Esc in the confirmation; one row per wheel tick). Legacy fix: the wheel was
  inverted (a wheel-up tick moved the list down); `WorldMouseHandler.handleMouseWheel` now scrolls up on wheel-up, for
  the legacy screen and the document alike. Text shared through `worldSelect.WorldSelectText`. Legacy renderer removed in #302. Legacy change: the card's ellipsis drops a trailing space ("Named..."), as
  the engine's does.
- **Gate:** `ui.fidelity.WorldSelectDocumentGateTest`: 27 cases at `EXACT` (0 px) with `FLOAT_EXACT` geometry, the same
  hit regions and actions; keys, wheel, card rest/stickiness and the delete round trip scripted.

### world-select-info-card
- **Kind:** tooltip (hover popover). Owner: as world-select; state in `WorldStateManager.java:179-228`.
- **Entry:**
  - Opens 350 ms after hovering a row and closes 220 ms after leaving.
  - Closes on scroll, refresh or opening the dialog.
- **Input (existing):** has mouse priority over the rows (`WorldMouseHandler.java:40-48`). Buttons "Open Folder" and "Back Up" (the latter disabled while a backup runs).
- **Bindings:** Size, Chunks ("Measuring..."), Seed, Created, Last played, Play time, backup status and progress. Results expire after 12 s (`WorldBackupService.java:37`).
- **Layout:** `layout.cardBounds(row)`, anchored to the row.
- **Time:** `System.currentTimeMillis`, ticked from render (`WorldSelectScreen.java:162`).
- **Fixtures:** `WorldInfoCardStateTest` (timing with injected `nowMs`).
- **Fidelity:** `world-select/world-select-card_1920x1080_s1` `world-select/world-select-card-hover-folder_1920x1080_s1` `world-select/world-select-card-hover-backup_1920x1080_s1` `world-select/world-select-card-long_1920x1080_s1` `world-select/world-select-card-measuring_1920x1080_s1` `world-select/world-select-card-running_1920x1080_s1` `world-select/world-select-card-done_1920x1080_s1` `world-select/world-select-card-failed_1920x1080_s1` `world-select/world-select-many-card7_1921x1081_s1_25`
- **Migration (#299; migrated, legacy removed in #302):** part of `world_select.sbui` (see world-select): the card is a document box
  placed at the host's `card.x`/`card.y` (`WorldSelectLayout.cardBounds`, flipped above the row where the window is
  short), rows/buttons/status/progress bound to `worldSelect.card`, values and title ellipsized by `text-overflow`.
- **Gate:** `ui.fidelity.WorldSelectDocumentGateTest` (the card cases).

### world-select-delete-confirm
- **Kind:** dialog. Owner: as world-select.
- **Entry:** only the Delete button with a selection (`WorldMouseHandler.java:151-157`). There is no keyboard route in.
- **Input (existing):**
  - **Enter confirms the delete**, Esc cancels (`WorldInputHandler.java:45-57`).
  - A click outside the panel cancels (`WorldMouseHandler.java:166-181`).
- **Draw:** 0xCC scrim, panel, "Delete World?", Delete/Cancel (renderer :366-391).
- **Fixtures:** the `delete` cases of `LegacyWorldSelectBaselineTest` (#299).
- **Fidelity:** `world-select/world-select-delete_1920x1080_s1` `world-select/world-select-delete-hover-confirm_1920x1080_s1` `world-select/world-select-delete-hover-cancel_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** part of `world_select.sbui`: a scrim box (click = `.cancel-delete`) under a
  sibling panel (clicks inside never reach the scrim); Enter/Esc in the code-behind. The first dialog for the reusable
  set: the settings UI-scale confirmation can follow its shape.
- **Gate:** `ui.fidelity.WorldSelectDocumentGateTest` (the delete cases and the scrim/Escape script).

### world-select-create-dialog
- **Kind:** dialog. **Unreachable in production.**
  - Render (renderer :330-364), keys (`WorldInputHandler.java:76-88,160-196`), mouse (:183-208) and validation all exist.
  - `WorldStateManager.openCreateDialog()` (:301-306) has callers only in tests.
- **Input (existing, if revived):** name and seed fields; Backspace edge-only (no repeat); DELETE removes the last character; Ctrl+V.
- **Notes:** the empty-list hint still says "click 'Create New World'" while the button reads "Create World".
- **Fixtures:** `WorldStateManagerTest` only.
- **Decision:** (#299) not migrated (`n/a`). New worlds are made through character creation and the terrain mapper;
  the document has no create dialog, and the dead legacy code goes when the legacy screen is retired.
  **(#302) retired:** the dialog's state (`WorldStateManager` name/seed fields, `openCreateDialog`), its key handling
  (`WorldInputHandler`, deleted) and `WorldActionHandler.createWorldFromDialog` are deleted. Nothing visible changed.

### character-creation
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.characterCreation.CharacterCreationScreen` (own MasonryUI) with StateManager, ActionHandler, InputHandler, MouseHandler, `CharacterCreationLayout`, `CharacterCreationTab` and `renderers.{SkijaCharacterCreationRenderer, BackgroundTabRenderer, AbilityScoreTabRenderer, ClassAbilitiesTabRenderer, SkillsTabRenderer, FeatsTabRenderer, LooksTabRenderer, CosmeticOptionsRenderer, CharacterModelPreviewRenderer}`.
  - Created at GS:89, never disposed.
  - `reset()` runs on the WorldSelect create path and on Back. It is **not** run when the server sends `NeedsCharacterCreation` (`network/.../ClientWorldView.java:641-648`).
  - FR:107 calls `updateLabelsForMode()` every frame. In join mode the footer reads "Main Menu" / "Enter World".
- **Entry:** WorldSelect Create/N/Enter-with-no-worlds; Terrain mapper "Character"; server `NeedsCharacterCreation` (join).
- **Exits:**
  - Back → WORLD_SELECT; in join mode, shutdown + MAIN_MENU.
  - Next → TERRAIN_MAPPER; in join mode, `MultiplayerSession.submitCharacterCreation`.
- **Input (existing):**
  - **Keyboard is dead.** `handleInput` is a no-op, and MIR `onKey` has no CHARACTER_CREATION case, so the Tab/Esc handler (`CharacterCreationInputHandler.java:27-34`) never runs.
  - **Since #302 (user decision):** Escape opens a leave confirmation in the document ("Leave Character Creation?";
    Stay / Leave, Enter confirms, Escape or a press on the scrim stays; join mode adds a disconnect warning). Leave runs
    the footer's Back (`nav back`). Tab is consumed by the document and does nothing (explicitly disabled for now).
    Pinned by `CharacterCreationDocumentInteractionTest.escapeAsksBeforeLeavingAndTabIsDisabled`.
  - Mouse: hover; any press except release hits footer → tabs → content (`CharacterCreationMouseHandler.java:45-59`).
  - Wheel scrolls the active Class, Skills or Feats tab by 24 px regardless of the cursor.
- **Assets:**
  - `/ui/recipeScreen/Elm_UI.sbt` via MTextureRegistry (wood tiles)
  - class and ability icons via AbilityIconCache
  - the REMOTE_PLAYER SBE model for the preview
- **Bindings:** `CharacterStats`; the class, background, skill and feat registries; `PlayerLooks`.
  - Hair and hat clicks write `Settings` and **call `saveSettings()` on every click** (`PlayerLooks.java:40-50`). `reset()` does not undo them.
  - `Game.initWorldComponents` copies these stats into the player on every world init, including existing worlds (`core/Game.java:186-205`).
- **Layout:** left panel at 35 % of the width, 72 px footer, 40 px tab bar. Everything else is absolute px. Fonts come from unscaled `fonts().get`, so **uiScale is ignored**.
- **Time:** preview orbit uses `getTotalTimeElapsed()`.
- **Sound:** menu music.
- **Custom draw:** 3D player preview (Hard visuals #1, row `entity-preview-renderer`).
- **Fixtures:**
  - `CharacterCreationLayoutTest` (13)
  - `AbilityScoreTabRenderTest`: headless raster pixel probe
  - `AppearanceTabsTest`: raster render plus click
- **Notes:**
  - Scrolled-out Skills/Feats/ClassAbilities buttons stay clickable.
  - ClassAbilities hit-tests five spend slots regardless of the class.
  - `handleClick` recomputes the layout from `Game.getWindowWidth/Height` rather than its parameters.
- **Fidelity:** `character-creation/character-creation-ability_1920x1080_s1` `character-creation/character-creation-background_1280x720_s0_75` `character-creation/character-creation-background_1920x1080_s1` `character-creation/character-creation-background_1921x1081_s1_25` `character-creation/character-creation-background_3840x2160_s2` `character-creation/character-creation-classes-none_1920x1080_s1` `character-creation/character-creation-classes-scrolled_1920x1080_s1` `character-creation/character-creation-classes_1280x720_s0_75` `character-creation/character-creation-classes_1920x1080_s1` `character-creation/character-creation-feats-owned_1920x1080_s1` `character-creation/character-creation-feats_1920x1080_s1` `character-creation/character-creation-hover-acquire0_1920x1080_s1` `character-creation/character-creation-hover-back_1920x1080_s1` `character-creation/character-creation-hover-bg1_1920x1080_s1` `character-creation/character-creation-hover-cls2_1920x1080_s1` `character-creation/character-creation-hover-equip1_1920x1080_s1` `character-creation/character-creation-hover-invest2_1920x1080_s1` `character-creation/character-creation-hover-minus4_1920x1080_s1` `character-creation/character-creation-hover-next_1920x1080_s1` `character-creation/character-creation-hover-next_1921x1081_s1_25` `character-creation/character-creation-hover-node5_1920x1080_s1` `character-creation/character-creation-hover-plus0_1920x1080_s1` `character-creation/character-creation-hover-tab3_1920x1080_s1` `character-creation/character-creation-hover-talent1_1920x1080_s1` `character-creation/character-creation-hover-tile2_1920x1080_s1` `character-creation/character-creation-hover-train0_1920x1080_s1` `character-creation/character-creation-hover-undo_1920x1080_s1` `character-creation/character-creation-looks_1920x1080_s1` `character-creation/character-creation-skills-scrolled_1280x720_s0_75` `character-creation/character-creation-skills-weapons_1920x1080_s1` `character-creation/character-creation-skills_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/character_creation.sbui`
  (`UI/stonebreak/ui/screens/character_creation.omui`); legacy renderer removed in #302. A state
  document (`GameScreens.stateDocument(CHARACTER_CREATION, ...)`); the keyboard stays dead, as before.
  - **Controller unchanged:** `CharacterCreationScreen` keeps the stats, the three scroll offsets (now clamped once per frame
    by `clampScrolls()`, the legacy renderers' clamp), Back/Next and join mode (`updateLabelsForMode` from the contract's
    poll). Every press runs the legacy rule of that control through `CharacterCreationActionHandler` (spending needs
    points, an acquired feat / equipped cosmetic takes no press).
  - **Pointer:** one root `pointer-down` (left) addressed by target; the wheel scrolls the active list wherever the pointer
    is (24 px a notch). Fixed by construction: rows scrolled out of a list's clip no longer take presses (the legacy kept
    their last bounds live), and Class Abilities no longer hit-tests five spend slots for a two-ability class.
  - **Data:** `stonebreak:screen.character-creation` 1 (`ui.runtime.contracts.CharacterCreationContracts`): root
    `characterCreation` (active tab, the window layout in float pixels from `CharacterCreationLayout` +
    `CharacterModelPreviewRenderer.previewRect`, the tab strip measured with the screen's fonts
    (`SkijaCharacterCreationRenderer.tabMetrics`), footer/preview labels, point counters, class header, six ability tiles,
    clamped scrolls) and collections `ccBackgrounds`, `ccClasses`, `ccAbilities`, `ccSkills`, `ccFeats`, `ccHair`,
    `ccHats`.
  - **Document:** every pane's inner geometry at the legacy device px (the screen never honoured the UI scale). Providers:
    `stonebreak:wood-panel` (`WoodPanelFill`, the left panel's tinted elm wood, shared with the legacy renderer),
    `stonebreak:ability-icon` (class/ability icons through `AbilityIconCache`), `stonebreak:entity-preview` (the orbiting
    player with hair and hat; GL, replacing the raw-GL pass after the Skija frame). New engine surfaces `tab-dim`,
    `tab-disabled`, `mini-button(-hover/-disabled)` and `slot` (the item-slot frame on any element). Lists scroll by
    moving the list inside a clipping box (`top: -scroll`).
- **Daedalus:** five tabs (Background / Ability Score / **Talents** / Looks / Clothing); inside Talents an MTabBar
  (8 px in, 30 high) over the Class Abilities / Skills / Feats panes (6 px under it), and a centred **Undo** in the footer
  (`CharacterStats.undoLastAllocation`; disabled with nothing to undo). Contract `stonebreak:screen.character-creation` 2
  (`pane`, `layout.talentBar/talentContent`, `talents`, `undoDisabled`, `.talent {sub}`, `.nav {name: undo}`). Re-frozen
  from the document with `CharacterCreationFixtures.rects` / `footerButtons` (legacy formulas) as the rect oracle.
- **Heracles (weapon training, contract 3):** the Skills pane gains the character sheet's General | Weapons
  toggle (`CharacterCreationStateManager.getSkillMode`, `rpg.SkillListMode`). Weapons lists `ccWeapons`: one row per
  `WeaponGroup` from `rpg.proficiency.WeaponTraining`, which the sheet uses too, with Train buttons that spend the
  starting WTP (undo takes it back), plus the WTP hint. New actions are `.skill-mode {mode}` and `.train {id}`. The
  header reads `SP Remaining: N    WTP: N` on General and `WTP Remaining: N` on Weapons. The skills, skills-scrolled
  and hover-invest2 cases were re-frozen from the document (pixels, plus the additive `mode0/1` rects), and
  skills-weapons, hover-mode1 and hover-train0 were added. The rest of geometry.json was spliced back unchanged:
  clothing's pre-existing `equip2..6` failure is deliberately not re-frozen.
- **Heracles (Looks merges Clothing, 2026-10-14, user decision):** four tabs (Background / Ability Score / Talents /
  Looks); `CharacterCreationTab.CLOTHING` and `#pane-CLOTHING` are gone. `#pane-LOOKS` holds two half-width columns,
  `#looks-hair` (the `ccHair` list) and `#looks-hats` (the `ccHats` list), side by side because the stacked lists
  (~660 px) overflow the 596 px content at 720p and the pane does not scroll. Actions are unchanged (`.hair`, `.hat`).
  The gate's `equipN` rects are the hair column's buttons, `hatN` the hat column's; the clothing case is dropped and
  every remaining case re-frozen from the document (the tab strip lost a tab), which also retires clothing's failure.
- **Heracles (Grim Dawn style class tree, contract 4, 2026-10-14):** the Class Abilities pane drops the core-ability
  list (`ccAbilities`, `.spend {index}`) for the class talent tree shared with the character sheet
  (`ui.classTree.ClassTreeModel`, published as cell `ccTree`): a mastery bar notched at the tier gates, an icon grid
  (core row, then one row per path, Tier I to IV left to right, connectors lit once the parent has a rank, frames
  shaped by node type, rank pills), and a detail panel beside the grid (under it when the pane is narrow) for the
  hovered node, else the last clicked one, else the core passive. New actions are `.rank {key}` (any node of the shown
  class, so the starting CP can go into a Tier I path node) and `.hover {key}`. The document needs `ui-text` (the
  wrapped description) and `ui-motion` (the modifier's 45° diamond). The gate's `spend<i>` rects become `node<i>`, placed
  from the model's own grid; `hover-spend1` became `hover-node5`. The six class-pane cases were re-frozen from the
  document. Every other case was checked pixel- and geometry-identical before `geometry.json` was replaced.
  **Path-granted abilities (same day, user decision):** core abilities are no longer bought. Each path grants one
  (`TalentPath.ability`), and a rank anywhere in it unlocks that ability (`CharacterStats.hasAbility`). The core row
  shows them as locked or lit with no rank pill, each path row names its ability under the path name, and a Tier I
  hint reads "…, unlocks <ability>". The class-pane cases were re-frozen again on the same terms.
- **Gate:** `ui.characterCreation.fidelity.CharacterCreationDocumentGateTest` (32 cases: Background at every standard
  viewport; Ability Score, Class Abilities with no class / Berserker (icons, multi-line descriptions) / Monk scrolled,
  Skills plain and scrolled, Feats unowned and owned, Looks at 1920x1080, Class Abilities also at 1280x720;
  hovers over a tab, Back, Next, a background row, a tile, [+], [-], a class row, Spend, +1 SP, Acquire and Equip;
  geometry `FLOAT_EXACT`, pixels `EXACT`; the 3D preview is GL and absent on both raster sides),
  `CharacterCreationDocumentInteractionTest` (background, tabs, [+]/[-], class, Spend, +1 SP, wheel clamp, Acquire,
  refused while not showing).

### terrain-mapper
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.terrainMapper.TerrainMapperScreen` (own MasonryUI and own WorldDiscoveryManager) with `managers.{TerrainMapperStateManager, TerrainPreviewCache}`, `handlers.*`, `renderers.{SkijaTerrainMapperRenderer, TerrainMapRenderer, TerrainSidebarRenderer, TerrainFooterRenderer}`, `components.TerrainMapViewport`, `visualization.*` (7 visualizers) and `TerrainMapperLayout`.
  - Created at GS:90. State persists across visits.
  - `reset()` (which randomizes the seed) runs only on Back or after a successful create.
- **Entry:** Character creation Next.
- **Exits:**
  - Back/Esc → reset + WORLD_SELECT. This skips character creation.
  - "Character" → CHARACTER_CREATION.
  - Create/Enter → writes `world.json` + `metadata.json` (with spawn) → `startSingleplayer` (`TerrainActionHandler.java:57-108`).
- **Input (existing):**
  - Key callback (`TerrainInputHandler.java:38-50`): Backspace with repeat; Tab toggles the field; **Enter creates the world even with no field focused**; Esc goes back; Ctrl+V pastes.
  - Char input goes to the focused field.
  - Mouse: press on the map starts a drag-pan; a release within 4 px of the press sets spawn (`TerrainMouseHandler.java:30-116`). Hover samples the visualizer synchronously for a readout.
  - Wheel zooms ×1.15 (0.25–8) about the cursor, map only.
- **Assets:** none (fonts only).
- **Bindings:** `NoiseRouter` → `HeightMapGenerator` → `BiomeManager`, rebuilt **synchronously on every seed keystroke** (StateManager :236-238).
- **Layout:** absolute px: sidebar 320, footer 88, 180×44 buttons (`TerrainMapperConfig.java:13-30`). Ignores uiScale.
- **Time:** caret uses `currentTimeMillis`; interaction cooldown uses `nanoTime` (6 px sample step while interacting, 2 px when settled).
- **Custom draw:** live noise raster (Hard visuals #11).
- **Fixtures:** none.
- **Performance:** the preview rebuild uses a parallel stream but blocks the render thread (`TerrainPreviewCache.java:92-112`) and allocates a new `byte[]` + `Image` per rebuild (≈400k samples at 1080p).
- **Notes:** a blank seed previews seed 0 but creates a random seed (StateManager :240-241 vs ActionHandler :65-69).
- **Fidelity:** `terrain-mapper/terrain-mapper-blink-off_1920x1080_s1` `terrain-mapper/terrain-mapper-default_1280x720_s0_75` `terrain-mapper/terrain-mapper-default_1920x1080_s1` `terrain-mapper/terrain-mapper-default_1921x1081_s1_25` `terrain-mapper/terrain-mapper-default_3840x2160_s2` `terrain-mapper/terrain-mapper-error_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-character_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-character_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-create_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-create_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-gen0_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-gen0_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-gen1_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-gen1_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-map_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-map_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-mode3_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-mode3_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-name_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-name_1921x1081_s1_25` `terrain-mapper/terrain-mapper-hover-spawn_1920x1080_s1` `terrain-mapper/terrain-mapper-hover-spawn_1921x1081_s1_25` `terrain-mapper/terrain-mapper-spawn_1920x1080_s1` `terrain-mapper/terrain-mapper-standard_1920x1080_s1` `terrain-mapper/terrain-mapper-typed_1920x1080_s1` `terrain-mapper/terrain-mapper-zoomed_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/terrain_mapper.sbui` (`UI/stonebreak/ui/screens/terrain_mapper.omui`); legacy renderer removed in #302. A state document (`GameScreens.stateDocument(TERRAIN_MAPPER, ...)`).
  - **Controller unchanged:** `TerrainMapperScreen` keeps the keyboard: the document has no text entry, and
    `MenuInputRouter.keepsKeyboard(TERRAIN_MAPPER)` still routes keys and characters to `TerrainInputHandler`
    (typing with the field filters, Backspace, Tab, Enter creates, Esc back, Ctrl+V). The seed preview rebuild, world
    creation and every rule stay; the pointer rules are now addressed by target (`TerrainMouseHandler.pressButton/
    pressField/pressMap/release/move/wheel`).
  - **Pointer:** a root `pointer-down` (left) in the legacy precedence (a button, incl. a disabled one, which takes the
    press and does nothing; a view mode; a field; the map), `pointer-up` (ends a drag; a press that moved < 4 px sets the
    spawn), every `pointer-move` (drag-pan, the readout) and `wheel` (zoom about the pointer, map only), in window pixels.
  - **Data:** `stonebreak:screen.terrain-mapper` 1 (`ui.runtime.contracts.TerrainMapperContracts`): root `terrainMapper`
    (fields as typed/displayed, focus, the caret on `UiWallClock`, view modes, spawn state and label, error, readout).
  - **Document:** `TerrainMapperLayout` in device px (anchored to the window edges; no code-behind layout). The map is the
    provider `stonebreak:terrain-map` (the legacy `TerrainMapRenderer.paint` over the screen's state: noise raster cache,
    spawn waypoint, hover crosshair, frame). Fields: a 3 px rounded fill plus a square 1.5 px stroke centred on the edge;
    the caret after a hidden measuring copy of the typed text. New engine symbols `nav-left`/`nav-right`
    (`MPainter.navArrow`, the `MButton.Arrow` glyph, two-pass with the house shadow) for the Character button.
- **Daedalus:** the sidebar picks the **terrain generator** (Standard Generation / DaedalusTGM-Exp; hovering the
  experimental one shows its warning tooltip) before the chosen generator's Map Mode grid (two columns, 16 px labels; none
  before a pick), and the spawn section follows the mode rows (`TerrainMapperLayout(w, h, modeCount)`). Create waits for
  a generator; the footer reads "Mode: … · Terrain: …". The map is the branch's preview loader (asynchronous sampling), so
  captures keep the real map only while no generator is picked (its prompt) and stand in the empty map otherwise.
  Contract `stonebreak:screen.terrain-mapper` 2. Re-frozen from the document with `TerrainMapperFixtures.rects` as the
  rect oracle.
- **Gate:** `ui.terrainMapper.TerrainMapperDocumentGateTest` (21 cases: the default screen at every standard viewport;
  caret off, typed + seed focused + Biome, spawn set + Temperature, zoomed and panned, an error at 1920x1080; hovers over
  the map (crosshair + readout), Create, Character, a view mode, the disabled spawn button and a field at 1920x1080@1 and
  1921x1081@1.25; geometry `FLOAT_EXACT`, pixels `EXACT`, the live map included), `TerrainMapperDocumentInteractionTest`
  (modes, field focus, map press sets the spawn, spawn buttons incl. disabled, drag pans without a spawn, wheel on/off the
  map, Create validates, Tab/Enter/typing fall through to the screen, refused when not showing).

### loading-screen
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.LoadingScreen` + `ui.SkijaLoadingScreenRenderer`, created at GS:87.
  - `show()` resets and calls `setState(LOADING)` (`LoadingScreen.java:74-85`, from `core/world/ClientWorldBuilder.java:90-93`).
  - `hide()` → PLAYING (`ClientWorldBuilder.enterPlay` :195-199).
  - The failure path goes to MAIN_MENU without `hide()`, so `visible` stays true (`ClientWorldBuilder.java:205-218`).
- **Input (existing):**
  - Polled Esc → MAIN_MENU only if `hasError` (:205-213). `hasError` is never set, so it is unreachable.
  - Mouse events fall through to IH and do nothing.
- **Assets:** logo with a drop-shadow `ImageFilter`; font.
- **Bindings:** `updateProgress(stage)` is called from `world/World.java:313`, `ChunkMeshLifecycle.java:83` and `TerrainGenerationSystem.java:975`, possibly off-thread, on non-volatile fields.
  - The bar shows stage index out of 10 fixed strings, not real progress (:27-38,93-105).
- **Layout:** absolute px around centre (400×30 bar, logo 120 px). Ignores uiScale.
- **Time:** none.
- **Custom draw:** 0xD9 scrim over a cleared framebuffer, with no world behind it.
- **Fixtures:** none.
- **Performance:** **`ensureFonts()` allocates 9 native Skija `Font`s every frame and never closes them** (`SkijaLoadingScreenRenderer.java:90-103,112`).
- **Notes:**
  - The error panel, sub-stage line, ETA and recovery actions are dead (renderer :201-311).
  - The severity colours lack an alpha byte.
  - The bullets are glyphs the font does not have.
- **Fixtures:** `ui/fidelity/LegacyLoadingBaselineTest` + `LegacyLoadingCapture` (#299): the real renderer on the
  raster stage, which now carries the menu logo (`UiRaster` serves `getStonebreakLogo`); stages `first`,
  `caves`, `meshing`, `density` (an alias); a check that the UI scale moves nothing.
- **Fidelity:** `loading/loading-first_1920x1080_s1` `loading/loading-pregen_1280x720_s0_75` `loading/loading-pregen_1920x1080_s1` `loading/loading-pregen_1921x1081_s1_25` `loading/loading-pregen_3840x2160_s2` `loading/loading-pregen_800x600_s1` `loading/loading-services_1920x1080_s1` `loading/loading-stream_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/loading.sbui` + the shared image
  `stonebreak:ui/images/stonebreak_logo` (`ui/shared/stonebreak/ui/images/stonebreak_logo.png`), authored in Open Mason
  ("Stonebreak Menus": `UI/stonebreak/ui/screens/loading.omui`). Contract `stonebreak:screen.loading` 1 publishes
  `loading` (`stage`, `progress`, `percent` written by `LoadingScreen.percentText`, `runtime.contracts.LoadingRecord`).
  The stage fields are now `volatile` (reported from generation threads). Every length and font is `dpx`: the legacy
  screen ignores the UI scale, and so does the document (switching the units to logical px would make it scale).
  The logo uses `-sb-sampling: nearest-raw` and the image drop shadow. The dead error panel / sub-stage / ETA are not
  in the document (nothing sets them). **Changed:** leaving LOADING by any route other than `hide()` (a failed
  build, a disconnect) now `dismiss()`es the screen (`GameStateController.setState`), so neither presentation lingers.
  Legacy renderer removed in #302.
- **Daedalus:** the bar follows the branch's `LoadProgressTracker` (phases, a detail line such as "Chunks 37/81",
  eased fill; no fill under 4 px), the bar 55 px under the middle. Contract `stonebreak:screen.loading` 2 (`detail`).
  Fixtures drive the tracker on a hand-moved clock (`DocumentLoadingCapture.Timeline`). Re-frozen from the document with
  `DocumentLoadingCapture.rects` as the rect oracle.
- **Gate:** `ui.fidelity.LoadingDocumentGateTest` (all 8 cases at `FLOAT_EXACT` + `EXACT`: 0 pixels differ, logo and
  shadow included; the bar follows reports; clicks do nothing).

### settings
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.settingsMenu.SettingsMenu` (own MasonryUI) with `managers.{StateManager, SettingsManager}`, `handlers.{ActionHandler, InputHandler, MouseHandler}`, `components.ScrollableSettingsContainer` (MScrollContainer), `renderers.SkijaSettingsRenderer` and `config.{CategoryState, SettingsConfig}`.
  - Created at GS:83. Widgets are built once from `Settings`. Category and scroll persist; there is no reset on show.
  - Entering SETTINGS hides F3 (GSC:114-119).
- **Entry:**
  - Main menu, with `setPreviousState(MAIN_MENU)`.
  - Pause menu Settings: `setPreviousState(PLAYING)` and the pause menu is hidden (UMR:186-193).
- **Exits:** Back/Esc → `goBack()`, which discards an un-applied UI scale change, then either:
  - PLAYING, i.e. **straight back to gameplay, not to the pause menu**, redirected to FOCUS_BATTLE when a battle is active; or
  - MAIN_MENU (`ActionHandler.java:137-166`).
- **No world behind it:** FR:119-122 draws only this screen.
- **Categories:**
  - General: Resolution dropdown, UI Scale slider (deferred apply).
  - Quality: Leaf Transparency, Water Animation, Clouds, God Rays, Shadows, Shadow Quality dropdown, Shadow Distance, Smooth Lighting.
  - Performance: Render Distance, VSync, Max FPS.
  - Advanced: Arm Model dropdown, LOD toggle, LOD Distance, LOD Quality dropdown.
  - Extras: Crosshair style dropdown (6), Crosshair Size 4–64, Player Name Tags.
  - Audio: Master, Music volume, Music toggle.
  - Footer: Apply, Back.
  - Wiring is in `StateManager.java:282-335`; option arrays in `SettingsConfig.java:13-97`.
- **Input (existing):**
  - Polled (`InputHandler.java:31-109`). These are **level-triggered**, so a tap repeats every frame:
    - Left/A and Right/D change category.
    - Up/W and Down/S move rows, including the virtual Apply/Back rows.
    - Shift+Left/Right adjusts the value (except UI scale).
  - Edge-detected: Enter activates the row (toggles a dropdown, flips a toggle, Apply or Back); Esc goes back.
  - **Keyboard focus is never drawn**: `updateButtonSelectionStates` clears it every frame (StateManager :347-377).
  - Mouse:
    - **Any button** press goes to the open dropdown, then the scrollbar, categories, widgets and Apply/Back (`MouseHandler.java:46-134`).
    - Move drags sliders and the scrollbar.
  - Wheel goes to MScrollContainer.
  - No key callback and no text.
- **Bindings/actions:**
  - Widgets mutate `Settings` immediately.
  - Apply calls `saveSettings()` and pushes audio, crosshair, window resize (`glfwSetWindowSize` + `Main.refreshWindowSize`), world distances and `client.sendViewDistance` (ActionHandler :77-92, `SettingsManager.java:23-151`).
  - Back without Apply leaves the changes live but unsaved.
  - Leaf Transparency and Smooth Lighting rebuild chunks.
- **Layout:** fully × uiScale via `SettingsConfig.getScaled*`.
  - Panel `min(700·s, 0.92w) × min(550·s, 0.92h)`.
  - The category column at centre − 320·s is not clamped.
  - 80·s row pitch, culling with a 50·s buffer.
- **Time:** `scrollMath.update(1f/60f)` per rendered frame, so easing depends on FPS (renderer :66-68).
- **Sound:** menu music, but only when no world exists (GL:98).
- **Custom draw:** none special. There is **no crosshair preview**.
- **Fixtures:** `CategoryStateTest` only.
- **Performance:** `refreshLabels()` rebuilds about 20 strings every frame.
- **Notes:** culled widgets keep stale bounds, so they can be clicked outside the clip.
- **Fixtures (#299):** `ui/fidelity/LegacySettingsBaselineTest` + `LegacySettingsCapture` over `SettingsFixtures` (every
  shown value pinned and restored, the countdown on a pinned clock via `StateManager.setClock`); the renderer reports its
  parts to a layout sink and draws the shared `DirtBackdropProvider.paint` backdrop.
- **Fidelity:** `settings/settings-general_1920x1080_s1` `settings/settings-general_1280x720_s0_75` `settings/settings-general_3840x2160_s2` `settings/settings-general_1921x1081_s1_25` `settings/settings-quality_1920x1080_s1` `settings/settings-quality_1280x720_s0_75` `settings/settings-quality_3840x2160_s2` `settings/settings-quality_1921x1081_s1_25` `settings/settings-performance_1920x1080_s1` `settings/settings-advanced_1920x1080_s1` `settings/settings-extras_1920x1080_s1` `settings/settings-audio_1920x1080_s1` `settings/settings-general-hover-category2_1920x1080_s1` `settings/settings-general-hover-row0_1920x1080_s1` `settings/settings-general-hover-apply_1920x1080_s1` `settings/settings-general-hover-back_1920x1080_s1` `settings/settings-audio-hover-row2_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/settings.sbui` with new shared components `dropdown_button`
  (closed MDropdown look + chevron, `open` class) and `house_slider` (MSlider: label, track, fill, thumb; the instance is the
  3x-tall press area), plus `house_button` (`scaled`, `selected`). A state screen (SETTINGS). Contract
  `stonebreak:screen.settings` 1 (`runtime.contracts.SettingsMenuContracts`, beside the value contract
  `stonebreak:settings`): root `settingsMenu` (title y and scroll offset in device px, categories, the selected category's
  rows with kind/label/fraction/open/items, the scrollbar thumb, the confirmation) and actions `.press {target, fraction}`,
  `.drag`, `.scrollbar`, `.scrollbar-drag`, `.release`, `.wheel`, `.key {key, shift}`. The legacy `SettingsMenu` stays the
  controller: the renderer was split into `layout` (scroll easing step, labels, positions; run by the contract poll while
  the document shows) and paint, and `SettingsMenu.press` applies the legacy precedence (confirmation modal, an open
  dropdown takes the press, then categories, rows, Apply, Back). The document sends presses on pointer-down (any button,
  as legacy), drags from a root `pointer-move` handler, the wheel over the viewport, keys through `on_input` (each OS
  repeat one step: the legacy poll was level-triggered, a step per frame). The viewport clips with the new engine style
  `-sb-clip: antialias`; the dropdown list is `-sb-layer: 1` (escapes the clip), the confirmation `-sb-layer: 2`.
  Legacy fix: rows outside the viewport no longer take presses (Quality's lower rows used to cover Apply/Back), and every
  row is placed each frame (culled rows kept stale bounds). Legacy renderer removed in #302.
- **Redesign (2026-12-06): an overlay sheet, no longer a state.** `GameState.SETTINGS` is gone. `ui.settingsMenu.SettingsOverlay`
  opens the sheet over the menu that asked for it (main menu: the state stays MAIN_MENU; pause menu: it stays PAUSED and
  the pause menu stays visible) and closes it with a 0.2 s slide-out; any state change closes it at once. Back, Escape and a
  press beside the sheet return to the menu underneath (in a world that is now the pause menu, not gameplay). The document
  was rebuilt in Open Mason as a right-docked sheet (40 % from the left; the whole width under 1000 logical px) from new
  shared components `sheet_tab`, `toggle_switch`, `value_slider`, `select_field` and `sheet_button`: a category tab bar, a
  `ScrollView` of rows (name left; switch, slider + value, or choice field + list right), Back/Apply, and the UI-scale
  confirmation as a card over the sheet. It lays itself out and scrolls: contract `stonebreak:screen.settings` **2** dropped
  the device-px geometry and the `.scrollbar`, `.scrollbar-drag`, `.wheel` actions, split each row's label into `name` /
  `value`, and added `open`, `context`, `category`, `focus`, and the rows' `on` / `focused`; `SettingsLayout` and
  `ScrollableSettingsContainer` are deleted. The menus underneath declare the contract and react to `settingsMenu.open` in
  their code-behind: the main menu fades its other entries and steps SETTINGS forward, the pause panel slides left beside
  the sheet and fades its other buttons. The legacy-look captures were replaced by captures of the new sheet (re-frozen
  from the document; there is no legacy oracle for a new design).
  **Skin:** the sheet is textured from one layered texture painted in Open Mason's Texture Editor,
  `UI/stonebreak/ui/textures/settings_skin.omt` (64 x 48, layers `stone` and `wood`), cut by the sprite sheet
  `settings_parts.sprites.json` (nine-slices at 3 px per texel, nearest): `slab` (the slate brick sheet, lists and the
  confirmation card), `beam` (the oak header), and the skins `stone_btn` (Back, Revert), `gilt_btn` (Apply, Keep) and
  `wood_btn` (choice fields), each with a hover region.
- **Gate:** `ui.fidelity.SettingsDocumentGateTest`: 22 cases at `EXACT` (0 px) with `FLOAT_EXACT` geometry and the same hit
  regions and presses; choice choose/close, a toggle flipped from its row, slider drag, list scrolling in a small window,
  keys, and closing by Back or a press beside the sheet, against the real menu.

### settings-ui-scale-confirm
- **Kind:** dialog. Owner: as settings.
- **Entry:** Apply with a changed UI scale. It applies the scale at once and starts a 10 s auto-revert countdown (`ActionHandler.java:99-132`, `SettingsMenu.java:82-86`, StateManager :510-531).
- **Input (existing):** modal for mouse and keyboard; Enter keeps, Esc reverts (`InputHandler.java:34-53`).
- **Draw:** 0xC8 scrim over the dropdown overlays (renderer :84-129).
- **Time:** countdown on `currentTimeMillis`, ticked from `handleInput` (under the document: from the contract poll).
- **Fixtures:** the `-confirm` cases of `LegacySettingsBaselineTest` (#299, pinned clock).
- **Fidelity:** `settings/settings-general-confirm_1920x1080_s1` `settings/settings-general-confirm-hover-keep_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** part of `settings.sbui` (layer 2: scrim, panel, texts bound to `settingsMenu.confirm`,
  Keep/Revert presses); Enter/Escape through `.key`.
- **Gate:** `ui.fidelity.SettingsDocumentGateTest` (the confirm cases).

### settings-dropdown-overlay
- **Kind:** overlay. Owner: `MDropdown` instances for Resolution, Arm Model, Crosshair, Shadow Quality and LOD Quality, drawn through the `MasonryUI.pushOverlay`/`renderOverlays` queue (`rendering/UI/masonryUI/MasonryUI.java:74-84`; renderer :80-81).
- **Input (existing):** an open dropdown consumes clicks first (`MouseHandler.java:136-155`). Shift+arrows move the option while it is open.
- **Fixtures:** `MDropdownInteractionTest` (widget level).
- **Fidelity:** `settings/settings-general-open_1920x1080_s1` `settings/settings-general-open-hover-item2_1920x1080_s1` `settings/settings-advanced-open_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** part of `settings.sbui`: each dropdown row carries its list (`-sb-layer: 1`, items
  bound to `rows[i].items`, `:hover`/`current` fills, a 2 px rim child drawn last); presses go through `.press item<k>`.
- **Gate:** `ui.fidelity.SettingsDocumentGateTest` (the open cases and the choose/close script).

### multiplayer-menu
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.multiplayerMenu.MultiplayerMenu` (+ shared `MultiplayerUIPainter`), created at GS:84. No reset; lazy fonts.
- **Entry:** main menu Multiplayer; Back/Esc from Host or Join.
- **Exits:** HOST_WORLD_SELECT, JOIN_WORLD_SCREEN, MAIN_MENU (`MultiplayerMenu.java:82-89`).
- **Input (existing):**
  - Mouse hover and left press.
  - **Esc is polled level-triggered** (:76-80). One Esc on Host/Join therefore cascades to MAIN_MENU (inferred from code).
  - No keyboard navigation; Enter does nothing.
- **Assets:** `Dirt.png`, font.
- **Layout:** centred 400×40 buttons at a 50 px pitch, fixed font sizes. Ignores uiScale.
- **Fidelity:** `multiplayer/multiplayer-plain_1920x1080_s1` `multiplayer/multiplayer-plain_1280x720_s0_75` `multiplayer/multiplayer-plain_3840x2160_s2` `multiplayer/multiplayer-plain_1921x1081_s1_25` `multiplayer/multiplayer-hover-host_1920x1080_s1` `multiplayer/multiplayer-hover-join_1920x1080_s1` `multiplayer/multiplayer-hover-back_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/multiplayer.sbui` ("Stonebreak Menus":
  `UI/stonebreak/ui/screens/multiplayer.omui`); contract `stonebreak:screen.multiplayer` 1 (`.host`, `.join`, `.back`).
  Legacy renderer removed in #302.
  Shared by the three: the documents follow the game state through `runtime.screens.StateScreens` (the frame
  renderer paints a state's document instead of its legacy screen); the dirt is the Skia-only provider
  `stonebreak:dirt-backdrop` (`runtime.providers.DirtBackdropProvider`, which the legacy `MultiplayerUIPainter` now
  also draws with); buttons are the shared `menu_button` component (#FFFFF0 text, lit #FFCC55, baseline 7 px under
  the middle); everything is `dpx` because these screens ignore the UI scale. Contracts in
  `runtime.contracts.MultiplayerContracts`; the legacy screen objects stay the controllers. Esc is still the legacy
  level-triggered poll. Fixtures: `ui/fidelity/LegacyMultiplayerBaselineTest` + `LegacyMultiplayerCapture` (the
  painter's layout sink names buttons and fields).
- **Gate:** `ui.fidelity.MultiplayerDocumentGateTest` (all 7 cases, 0 px; same hit regions and actions).

### host-world
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.multiplayerMenu.HostWorldScreen` (own WorldDiscoveryManager).
  - `onShow()` on entry (GSC:88-90): rediscover worlds, select index 0, load the port, clear status (`HostWorldScreen.java:58-64`).
- **Input (existing):**
  - Lists **only the first 8 worlds, with no scroll** (:97-101,138-141).
  - Port field: digits only, max 5, via the char callback (:172-177). Backspace and Enter via the key callback when focused.
  - Esc polled level-triggered (:165-170).
- **Actions:** validates the port 1–65535, saves it, calls `MultiplayerSession.startHosting` (:189-212).
- **Layout:** absolute Y (70/100/130…) under a centred X. Ignores uiScale.
- **Time:** caret on `currentTimeMillis`.
- **Notes:** the empty-list text had an em-dash, which rendered as tofu (:94); #299 made it a hyphen in both.
- **Fidelity:** `multiplayer/host-world-worlds_1920x1080_s1` `multiplayer/host-world-worlds_1280x720_s0_75` `multiplayer/host-world-worlds_3840x2160_s2` `multiplayer/host-world-worlds_1921x1081_s1_25` `multiplayer/host-world-empty_1920x1080_s1` `multiplayer/host-world-nine_1920x1080_s1` `multiplayer/host-world-worlds-focused_1920x1080_s1` `multiplayer/host-world-worlds-status_1920x1080_s1` `multiplayer/host-world-worlds-hover-row1_1920x1080_s1` `multiplayer/host-world-worlds-hover-start_1920x1080_s1` `multiplayer/host-world-worlds-hover-back_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/host_world.sbui` (`UI/stonebreak/ui/screens/host_world.omui`);
  contract `stonebreak:screen.host-world` 1: root `hostWorld` (the first eight worlds, selection, port, status) and
  `.select {index}`, `.start {port}` (runs `HostWorldScreen.startHosting`: validation, Settings, session start; its
  status line comes back and is published), `.back`. Still eight rows and no scrolling, as legacy. The port field is a
  `TextField` (`digits`, max 5, underscore caret); the code-behind fills it from the host on open and keeps the
  forwarding hint in step with it. Legacy renderer removed in #302.
- **Gate:** `ui.fidelity.MultiplayerDocumentGateTest` (all 11 cases, 0 px, the focused field's caret included).

### join-world
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.multiplayerMenu.JoinWorldScreen`.
  - `onShow()` loads `lastJoinHost`, port and username from Settings (`JoinWorldScreen.java:43-50`).
- **Input (existing):**
  - Fields: host (64 characters, overflows its 320 px box), port (digits), username (24).
  - Keys: Tab cycles focus, Enter unfocuses, Backspace with repeat. No paste.
  - Esc polled level-triggered (:133-137).
- **Actions:** validate → save to Settings → `MultiplayerSession.joinServer`. The status shows "Connecting..." while the screen stays put. The server then drives CHARACTER_CREATION or LOADING (:165-189).
- **Layout:** absolute px. Ignores uiScale.
- **Fidelity:** `multiplayer/join-world-filled_1920x1080_s1` `multiplayer/join-world-filled_1280x720_s0_75` `multiplayer/join-world-filled_3840x2160_s2` `multiplayer/join-world-filled_1921x1081_s1_25` `multiplayer/join-world-filled-focused_1920x1080_s1` `multiplayer/join-world-filled-status_1920x1080_s1` `multiplayer/join-world-filled-hover-connect_1920x1080_s1` `multiplayer/join-world-filled-hover-back_1920x1080_s1`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/join_world.sbui` (`UI/stonebreak/ui/screens/join_world.omui`);
  contract `stonebreak:screen.join-world` 1: root `joinWorld` (fields as last saved, status) and
  `.connect {host, port, username}` (runs `JoinWorldScreen.connect` with the typed fields cut to the legacy limits;
  returns the status and the username, "Player" when blank), `.back`. Fields are `TextField`s (`ascii`/`digits`,
  64/5/24). New vs legacy: Tab also reaches the buttons, long hosts scroll inside the field instead of overflowing it,
  the caret can move (the legacy field only appended). Legacy renderer removed in #302.
- **Gate:** `ui.fidelity.MultiplayerDocumentGateTest` (all 8 cases, 0 px; typed fields reach the actions).

### pause-menu-offline
- **Kind:** dialog.
- **Owner:** `com.stonebreak.ui.PauseMenu` + `ui.pauseMenu.SkijaPauseMenuRenderer`.
  - Created at GS:78; `cleanup()` at `GameShutdown.java:44` and `rendering/Renderer.java` cleanup.
  - Visibility is the `visible` flag (`PauseMenu.java:22`).
- **Entry:** Escape, polled in `UTK.pollEscape` (UTK:76-136). The pause menu is the last fallback, after recipe book, workbench, furnace, inventory, character, statistics and glossary.
  - `GSC.togglePauseMenu` (:141-153) toggles PAUSED/PLAYING.
  - Ignored while chat is open. Nothing else opens it: no focus-loss pause.
- **Input (existing):**
  - Left press via MIR default → `IH.processMouseButton` → `UMR.route`. Death menu, polled screens and chat come first (UMR:49-100).
  - `handlePauseMenuClick` (UMR:175-209):
    - Resume → toggle.
    - Statistics / Glossary → `GSC.open*`.
    - Settings → `setPreviousState(PLAYING)` + SETTINGS + hide.
    - Quit → `resetWorld` + MAIN_MENU + hide.
  - Hover via `UMR.onMouseMove` → `updateHover`.
  - Escape toggles it closed. No keyboard navigation.
- **Layout:**
  - 5 buttons: Resume, Statistics, Glossary, Settings, Quit.
  - `buttonOffset(slot,count) = (slot-(count-1)/2)*70` (renderer :52-54), centred.
  - Panel fixed at 520×560 × uiScale. Title "GAME PAUSED" at panelY + 70. Fonts rebuilt when the scale changes.
  - Hit-tests share the formula (`PauseMenu.java:105-116`).
- **Assets:** font only; stone painters (`MPainter.stoneSurface/panel`).
- **Time:** none. In PAUSED, GL:142-154 returns early: no world, chat or tooltip ticks.
- **Sound:** none.
- **Custom draw:**
  - 0x78 full-screen scrim.
  - **Drawn twice per frame in PLAYING/PAUSED**: `renderGameUI` → `renderActivePauseMenu` (FR:313, 398-406) and `renderModalMenus` (FR:431-435). That is two Skia paints, with the scrim stacked to about 72 %.
  - The depth curtain follows (row `effect-pause-depth-curtain`).
- **Fixtures:** `ui/PauseMenuTest`: hit-tests across `Resolutions.ALL`, hidden state, Resync hidden offline, hover = hit-test.
  `ui/fidelity/LegacyPauseBaselineTest` (#296): pixel baselines of the real renderer on a pinned CPU raster, scrim
  darkness (field 2 passes vs battle 1), hover isolation, renderer rects = the geometry oracle. Legacy capture for
  the #297 gate: `ui.fidelity.LegacyPauseCapture` (variants `field|battle`-`offline|online`[-`hover-<button>`]).
- **Fidelity:** `pause/pause-field-offline_1920x1080_s1` `pause/pause-field-offline_1280x720_s0_75` `pause/pause-field-offline_3840x2160_s2` `pause/pause-field-offline_1921x1081_s1_25` `pause/pause-field-offline-hover-quit_1920x1080_s1` `pause/pause-field-offline-hover-resume_1920x1080_s1`
- **Notes:**
  - **The Resume button never showed hover** (a hard-coded `false`) until #297 gave it the same hover as the other
    buttons, in the document and the legacy renderer alike (case `field-offline-hover-resume`).
  - Escape while the death menu is up opens an unclickable pause menu under it.
- **Migration (#297; migrated, legacy removed in #302):** shipped as `ui/documents/pause.sbui` (+ shared `ui/shared/stonebreak/ui/components/stone_button.omui`),
  authored in Open Mason (project "Stonebreak Menus": `UI/stonebreak/ui/screens/pause.omui`, component
  `UI/stonebreak/ui/components/stone_button.omui`). `PauseMenu` keeps the lifecycle and both draw calls; its
  `Presentation` seam (`ui.pauseMenu.PauseDocument`) opens the document as an `ownerPaints` screen, so the field pause is
  still composited twice and the battle pause once. Resume hovers like the other buttons (user decision, 2026-10-07; legacy changed to match). The
  legacy renderer was removed in #302 (no rollback). **Paused while dead (#302, user decision):** the pause menu opens
  above the death screen and is usable there (the legacy pause painted under it and never took input); Resume hands
  Respawn back. `FrameRenderer.renderModalMenus` paints pause / statistics / glossary / death in the order their
  documents opened (`DocumentScreenHost.stackIndex`), so the menu that takes the clicks is the one on top; dying while
  paused online still puts the death screen on top.
  New vs legacy: Tab/Enter keyboard focus on the buttons (legacy had none).
- **Gate:** `ui.fidelity.PauseDocumentGateTest` (all 12 committed cases at `FLOAT_EXACT` + `EXACT`: 0 pixels differ;
  hit regions and one action per button; Resync reflow on a live session change; a failing resync action).

### pause-menu-online
- **Kind:** dialog, a variant of pause-menu-offline.
- **Owner:** `PauseMenu.isResyncButtonVisible()` = `MultiplayerSession.isOnline()` = mode HOST or JOIN (`network/MultiplayerSession.java:64`), read live every frame. Singleplayer, even as integrated server + client, counts as offline.
- **Layout:** 6 buttons, with "Resync World" in slot 4 and Quit in slot 5. Offsets ±175 instead of ±140, so **every button moves 35 px**. The panel stays 520×560.
- **Actions:** Resync → `MultiplayerSession.requestFullResync()` (chunk audit + entity snapshot; −1 when not connected) → chat message → resume (UMR:194-202).
- **Fixtures:** since #296 `ui.UiOnlineState.override` is the seam (also feeds documents' `session.online`): `PauseMenuTest` covers the 6-button hit-tests,
  `LegacyPauseBaselineTest` the pixels. Live: `-Dstonebreak.autopause=<s>:online`.
- **Fidelity:** `pause/pause-field-online_1920x1080_s1` `pause/pause-field-online_1280x720_s0_75` `pause/pause-field-online_3840x2160_s2` `pause/pause-field-online_1921x1081_s1_25` `pause/pause-field-online-hover-resync_1921x1081_s1_25`
- **Gate:** `ui.fidelity.PauseDocumentGateTest` (the parent screen's gate; its cases include this element, #302).

### pause-menu-over-battle
- **Kind:** dialog, a variant.
- **Entry:**
  - In FOCUS_BATTLE, Escape through the HUD (`FocusBattleScreen.handleKeyInput` → `host.openPauseMenu`), or the MIR fallback for an unhandled Escape (MIR:248-266) → `FocusBattle.openPauseMenu` (`battle/stage/FocusBattle.java:578-589`).
  - That calls `suppressHeldUiToggleKeys` and then `togglePauseMenu` → PAUSED.
  - Battles are singleplayer-only, so this is always the 5-button layout.
- **Exits:** every resume path calls `setState(PLAYING)`, which is redirected to FOCUS_BATTLE (GSC:55-57).
- **Draw:** FR:144-147 → `renderFocusBattle`: world + frozen HUD + swirl/transition + `renderModalMenus`. The pause menu is drawn **once**, at about 47 % darkness, with no hotbar, chat or crosshair.
- **Time:** C1 and C2 freeze (GL:119-123 runs only in FOCUS_BATTLE). BATTLE music keeps playing.
- **Notes:** UTK:68 `battleOwnsToggles` keeps E, C, T and Q blocked under the pause.
- **Fixtures:** only checks that `openPauseMenu` is called (`FocusBattleScreenInputTest`, `ResultPanelTest`).
  The single-scrim menu itself is baselined over the fixture backdrop (the frozen battle frame behind it is not).
- **Fidelity:** `pause/pause-battle-offline_1920x1080_s1`
- **Gate:** `ui.fidelity.PauseDocumentGateTest` (the parent screen's gate; its cases include this element, #302).

### death-menu
- **Kind:** dialog.
- **Owner:** `com.stonebreak.ui.DeathMenu` + `ui.deathMenu.SkijaDeathMenuRenderer`. Created at GS:81. **Never cleaned up** (not in GameShutdown).
- **Entry:** `GL.updateGameWorld` checks `player.isDead()` and calls `setVisible(true)` (GL:229-240).
  - The state stays PLAYING; capture is forced off.
  - It never triggers in states that skip `updateGameWorld`.
  - **Reload while dead (#302, user decision):** a save made from the death screen stores health 0; loading it
    respawns the player (`StateConverter.applyPlayerData` → `Player.respawn`: world spawn, full health, spawn
    protection) instead of restoring a living player at 0 health where they died. `StateConverterRespawnTest`.
  - **Death menu follows the player (#302):** `GameLoop` shows it while the player is dead and hides it otherwise, so a
    menu left up by quitting while dead no longer survives into the next session (it kept the cursor free over no
    visible menu). **World spawn (#302):** `ServerLevel` no longer makes a returning player's saved position the world
    spawn (every respawn went to the last save spot); the world's persisted spawn is the respawn point, and the player
    still arrives where they saved. `ServerLevelSpawnTest`.
- **Input (existing):**
  - Left press on Respawn only (UMR:86-92, 159-173) → `player.respawn()`: client-local `DeathHandler.respawn` with no packet, then hide and recapture.
  - Hover via UMR. No keyboard.
- **Layout:** overlay 0xB4500000; "You Died!" at 96·s red with a +4 px shadow at centre − 100; one 360×50·s button at centre + 20·s (`DeathMenu.java:72-82`).
- **Time / sound:** none.
- **Fixtures:** `ui/fidelity/LegacyDeathBaselineTest` + `LegacyDeathCapture` (#299): pixel baselines of the real
  renderer (its layout sink reports the Respawn rect), hit region = `DeathMenu.isRespawnButtonClicked`, variants
  `dead` / `dead-hover-respawn`.
- **Fidelity:** `death/death-dead_1920x1080_s1` `death/death-dead_1280x720_s0_75` `death/death-dead_3840x2160_s2` `death/death-dead_1921x1081_s1_25` `death/death-dead-hover-respawn_1920x1080_s1` `death/death-dead-hover-respawn_1921x1081_s1_25`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/death.sbui` (+ shared `stone_button`), authored in Open
  Mason (project "Stonebreak Menus": `UI/stonebreak/ui/screens/death.omui`). `DeathMenu` keeps visibility (the game
  loop's trigger, cursor release) through a `runtime.screens.PresentationSlot`; GS installs a
  `runtime.screens.PresentedDocument` (`ownerPaints`, drawn where the legacy renderer drew in the modal pass).
  Respawn → host action `stonebreak:screen.death.respawn` (contract `stonebreak:screen.death` 1) →
  `ui.DeathMenuActions.respawn`, the rule the legacy click (UMR) now also calls; the action is refused unless the
  death menu is up. The title's +4 px shadow is unscaled in the legacy renderer: the shadow label sits at
  `left/top: 4dpx` (device pixels, #299) inside the title box. Legacy renderer removed in #302.
- **Gate:** `ui.fidelity.DeathDocumentGateTest` (all 6 cases at `FLOAT_EXACT` + `EXACT`: 0 pixels differ; same hit
  region and action; clicks beside the button do nothing; the shadow stays 4 device px off at scale 1.5).
  The source was written as a project file and normalised by the engine's `OmuiWriter` (the running editor predated
  `dpx`); it opens in Open Mason like any other.

### statistics
- **Kind:** screen (modal over the world).
- **Owner:** `com.stonebreak.ui.statisticsScreen.StatisticsScreen` + `SkijaStatisticsRenderer`. Created at GS:79, cleanup at `GameShutdown.java:47`.
- **Entry:** pause menu → `GSC.openStatisticsScreen` (:269-276): hides the pause menu, sets state STATISTICS (paused).
- **Exits:** only the Back left press (UMR:102-109) → `closeStatisticsScreen` (pause menu back, PAUSED).
- **Input (existing):**
  - **Escape does nothing**: STATISTICS is not polled (MIR:194-220), so the statistics branch of UTK.pollEscape (:123-127) is unreachable.
  - Hover via UMR:148-151.
- **Draw:** world behind (FR default branch) with no HUD.
- **Bindings:** `player.getStats()`:
  - kills total, plus per-type rows for Cows, Sheep and Chickens only (goose kills are counted but have no row)
  - damage dealt
  - distances and air time
- **Layout:** panel 520×580·s, rows at panelY + 115 every 30·s. `String.format` uses the default locale, so separators vary by locale.
- **Fixtures:** `ui/fidelity/LegacyStatisticsBaselineTest` + `LegacyStatisticsCapture` (#299): pinned stats
  (`sample()`: grouping, km, hours) or none, captured in `Locale.US`; the renderer takes a stats source and reports
  `panel`/`back` through its layout sink.
- **Fidelity:** `statistics/statistics-played_1920x1080_s1` `statistics/statistics-played_1280x720_s0_75` `statistics/statistics-played_3840x2160_s2` `statistics/statistics-played_1921x1081_s1_25` `statistics/statistics-fresh_1920x1080_s1` `statistics/statistics-played-hover-back_1920x1080_s1` `statistics/statistics-played-hover-back_1921x1081_s1_25`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/statistics.sbui` + shared components `stone_button` and
  the new `stat_row` (label + right-aligned value; instance classes `header` / `indent` pick the variants through
  `.header > .stat-row ...` selectors), authored in Open Mason ("Stonebreak Menus": `UI/stonebreak/ui/screens/statistics.omui`,
  `UI/stonebreak/ui/components/stat_row.omui`). Values bind `stats.text.*` of the new host root `stats` (contract
  `stonebreak:player.stats` 1, `runtime.contracts.StatsRecord`): numbers plus each one written by
  `statisticsScreen.StatisticsFormat`, the formatter the legacy renderer now also calls, so locale rules stay in Java.
  Back → `stonebreak:screen.statistics.back` (contract `stonebreak:screen.statistics` 1; refused unless the screen is up)
  → `closeStatisticsScreen`. The two separators are 1 device px in the legacy renderer: `height: 1dpx`. Root
  `-sb-font-grid: none` (this renderer sized fonts exactly). Paint order follows the legacy one (the section rule under
  the MOVEMENT header). Escape still does nothing here. Legacy renderer removed in #302.
- **Gate:** `ui.fidelity.StatisticsDocumentGateTest` (all 7 cases at `FLOAT_EXACT` + `EXACT`: 0 pixels differ; same Back
  hit region and action; values repaint when the host publishes; only Back reaches an action). Needed exact line
  boxes off the pixel grid and the new root `-sb-font-grid: none` (15 px rows at 0.75/1.25 were half-pixel-snapped;
  this renderer sized fonts exactly).
- **Post-migration (#180):** added a Goblins kill row and an ACTIVITY section (Time Spent Fishing, Bass Caught, Items
  Crafted; `StatsRecord` fields `killsGoblin`, `timeFishing`, `bassCaught`, `itemsCrafted`), so the panel is now 520×750·s
  with a second section rule at 535 and Back at 670. All 7 captures were re-frozen from the live document (the legacy
  oracle is gone); only the panel/Back y and height moved in `geometry.json`.
  The rows then moved into a `ScrollView` (`rows-scroll`, `.stats-scroll`: 550 high, `requires` gains `ui-scroll`) sized
  to fit today's rows exactly, so trackers added later scroll above Back instead of growing the panel. The section rules
  now ride inside the gaps (`.stats-gap > .stats-rule`, top 25) so they scroll with the rows; the view is inset 8 px
  (rows `margin` 8) on both sides so the clip never trims glyph antialiasing at fractional scales and the scrollbar has
  its own gutter. All 7 captures stayed pixel-identical.

### glossary
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.glossaryScreen.GlossaryScreen` + `GlossaryLayout` + `SkijaGlossaryRenderer` (own MasonryUI). Created at GS:80, cleanup at `GameShutdown.java:50`.
- **Entry/exit:** mirrors statistics (GSC:286-301, state GLOSSARY). **Escape is dead here too.**
- **Input (existing):**
  - Left press (UMR:111-125): `handleClick` selects a sidebar row or cycles the variant (wrapping, per type, stored in an EnumMap), then Back.
  - **Hover never updated** (`GlossaryScreen.updateHover` had no caller) until #299 wired it into `UMR.onMouseMove`.
- **Bindings:**
  - `EntityType.GLOSSARY_TYPES` = cow, sheep, chicken, goose.
  - `player.getEntityDiscoveries()` (seen variants, weakness), `PlayerStats.getKillsByType`.
  - Attributes are revealed after a kill; the weakness via Ranger Quarry study; plus special abilities.
- **Layout:** pure `GlossaryLayout`: panel ≤1100×700·s and ≤92 % of the window, 34 % sidebar, compressing rows, preview ≤250 px or 42 % (`GlossaryLayout.java:25-130`).
- **Time:** preview orbit and Idle clip on `getTotalTimeElapsed()`.
- **Custom draw:** raw-GL mob preview after `endFrame` (Hard visuals #1); hard `canvas.clipRect` panes; MStatRow bars; MBadge; MSymbol.
- **Fixtures:** `GlossaryLayoutTest` (7, geometry). `ui/fidelity/LegacyGlossaryBaselineTest` + `LegacyGlossaryCapture`
  (#299): pinned discoveries/kills through the screen's new data source (cow: 2 of 3 variants, weakness known,
  1,234 defeated; sheep seen; chicken complete; goose unseen), the renderer's layout sink (`panel`, `row0..3`,
  `left`/`right`, `back`), hit regions from `GlossaryLayout` as `handleClick` tests them. `Locale.US`.
- **Fidelity:** `glossary/glossary-cow_1920x1080_s1` `glossary/glossary-cow_1280x720_s0_75` `glossary/glossary-cow_3840x2160_s2` `glossary/glossary-cow_1921x1081_s1_25` `glossary/glossary-cow_800x600_s2` `glossary/glossary-sheep_1920x1080_s1` `glossary/glossary-chicken_1920x1080_s1` `glossary/glossary-goose_1920x1080_s1` `glossary/glossary-cow-variant2_1920x1080_s1` `glossary/glossary-cow-hover-back_1920x1080_s1` `glossary/glossary-cow-hover-row1_1920x1080_s1` `glossary/glossary-cow-hover-right_1920x1080_s1` `glossary/glossary-cow-hover-left_1921x1081_s1_25`
- **Migration (#299; migrated, legacy removed in #302):** shipped as `ui/documents/glossary.sbui` + shared components `stone_button`,
  `section_header` (MSectionHeader), `meter_row` (MStatRow, bar from a 0-1 `fraction`) and `icon_button` (30 px stone
  button with an `-sb-symbol`), authored in Open Mason ("Stonebreak Menus": `UI/stonebreak/ui/screens/glossary.omui`).
  The selection stays in `GlossaryScreen` (kept between visits): contract `stonebreak:screen.glossary` 1 publishes
  `glossary` (header, the four sidebar `entries[i]`, the selected entity, attributes, weakness; strings from
  `glossaryScreen.GlossaryText`, which the legacy renderer now also uses) and `glossaryAbilities` (a `ListView`; no
  entity has abilities yet), with actions `.select {index}`, `.cycle {delta}` (refused without two discovered
  variants) and `.back`. The 3D model is the `stonebreak:entity-preview` provider bound to `glossary.preview`
  (Hard visual #1 resolved: it now composes and clips with the document). The sidebar is a fixed column of four rows
  that shrink together like the legacy compression (a `ListView` would scroll instead). Legacy renderer removed in #302.
  **Changed in both (#299):** hover now works: `GlossaryScreen.updateHover` existed but nothing called it; the mouse
  router now feeds it (rows, arrows and Back light up, in the legacy renderer and the document alike). Escape is
  still dead here.
- **Gate:** `ui.fidelity.GlossaryDocumentGateTest` (all 13 cases at `FLOAT_EXACT` + `EXACT`: 0 pixels differ, small
  window included; same hit region and effect for every row, arrow and Back; a click script that the selection
  stays in the game). The 3D preview is GL on both sides and not in the raster capture (`DocumentStage.NO_GL`).

### inventory
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.inventoryScreen.InventoryScreen`, a facade over `core.{InventoryCraftingManager, InventorySlotManager, InventoryInputManager, InventoryController, InventoryLayoutCalculator}`, `handlers.InventoryDragDropHandler` and `renderers.InventoryRenderCoordinator`.
  - Built per world at GS:104-111 (skipped if the font or block texture array is missing).
  - `Inventory.setInventoryScreen` back-reference.
  - Never disposed: two MasonryUI per world load leak.
  - Closing returns held items (`InventoryController.java:38-43`).
- **Entry:** E (UTK:139-167) → INVENTORY_UI (unpaused). Blocked in battle, with chat open, with the workbench or recipe book visible, and in FURNACE_UI.
- **Exits:** E, Escape, C (to the character sheet), tab clicks. "Recipes" keeps the inventory visible underneath.
- **Input (existing):** polled once per frame in IH:115-118. UMR only swallows the event. Model is click-to-pick, click-to-place.
  - Left click, in priority (`InventoryInputManager.java:127-207`):
    - shift-click: output crafts all; crafting input back to inventory; main ↔ hotbar
    - holding a stack: output crafts one batch; double-click within 350 ms / 40 px (`currentTimeMillis`) gathers matching stacks; otherwise place
    - empty hand: tabs, Recipes, Craft All, Sort, pick up
  - Right click drops one; right-drag distributes one per slot.
  - Middle click balances the grid or sorts.
  - Scroll swallowed (IH:159-162). Q and T blocked. No number-key swap.
- **Assets:** font; item icons via `block-icon-renderer` and `item-icon-renderer` (SBO sprites with alpha, #330).
- **Bindings:** `Inventory`; `CharacterStats` (the left equipment/status/resistance column is placeholder).
- **Actions:** client-side `CraftingManager` craft / craftAll; sort; overflow `DropUtil.dropItemFromPlayer` → `sendDropItem(id,count)` (item state lost).
- **Layout:** `calculateThreeColumnLayout`: 180/10/centre/10/180 columns × uiScale.
  - `calculateLayout` prints a `System.err` warning on every call when the hotbar overflows (`InventoryLayoutCalculator.java:200-204`).
- **Draw (three phases, `InventoryRenderCoordinator.java:132-175`):**
  1. Skija: tabs, 0xBF6B6B6B panel, slots.
  2. GL: about 41 icons. Each Skija item icon opens its own frame and flush.
  3. Skija: counts.
- **Time:** `InventoryScreen.update` runs **twice per frame** in INVENTORY_UI (GL:155-158 and :184-187).
- **Fixtures:** `InventorySlotManagerTest` (33), `InventoryCraftingManagerTest`, `CraftingGridReturnTest`, `InventoryLayoutCalculatorTest`, `InventoryDragDropHandlerTest`. No input-manager, render or pick/place/render-agreement tests.
- **Notes:**
  - Placing a held stack on the side columns or tab strip **drops it into the world**: placement uses centre-column bounds (`InventoryDragDropHandler.java:41-66`).
  - Tab 0 is not hit-tested.
  - `handlers/InventoryMouseHandler.java` is dead.

- **Fidelity:** `inventory/inventory-empty-hover-equip0_1920x1080_s1` `inventory/inventory-empty-hover-recipes_1920x1080_s1` `inventory/inventory-empty-hover-sort_1920x1080_s1` `inventory/inventory-empty-hover-status5_1920x1080_s1` `inventory/inventory-empty-hover-tab0_1920x1080_s1` `inventory/inventory-empty-hover-tab1_1920x1080_s1` `inventory/inventory-empty_1280x720_s0_75` `inventory/inventory-empty_1920x1080_s1` `inventory/inventory-empty_1921x1081_s1_25` `inventory/inventory-empty_3840x2160_s2` `inventory/inventory-empty_800x600_s2` `inventory/inventory-stocked-hover-craft3_1920x1080_s1` `inventory/inventory-stocked-hover-craftall_1920x1080_s1` `inventory/inventory-stocked-hover-hot2_1920x1080_s1` `inventory/inventory-stocked-hover-main0_1920x1080_s1` `inventory/inventory-stocked-hover-main4_1921x1081_s1_25` `inventory/inventory-stocked-hover-output_1920x1080_s1` `inventory/inventory-stocked_1280x720_s0_75` `inventory/inventory-stocked_1920x1080_s1` `inventory/inventory-stocked_1920x1080_s1_8` `inventory/inventory-stocked_1921x1081_s1_25` `inventory/inventory-stocked_3840x2160_s2`
- **Fixed before the migration (#300):** a stack released over the side columns or the tab strip went into the
  world (the drop test used the centre column's bounds); it now goes back to its slot, only beyond all three
  columns and the strip is it dropped (`InventoryInputManager.isOutsidePanel`). `update` ran twice per frame in
  INVENTORY_UI (GameLoop). Right-click "place one" lost the stack's state. E and C opened the inventory / character
  sheet under the pause or death menu (unpausing the world); they are now ignored there (`UiToggleKeyHandler`).
  Regression: `ContainerSlotRulesRegressionTest`.
- **Migration (#300; migrated, legacy removed in #302):** shipped as `ui/documents/inventory.sbui` (OM project "Stonebreak Menus",
  `UI/stonebreak/ui/screens/inventory.omui`), over the shared `item_slot` and `house_button` components and the
  engine `-sb-surface: tab|tab-hover|tab-active` and `-sb-symbol: crafting-arrow`. `InventoryScreen` keeps the
  lifecycle and every slot rule; its presentation (`ui.runtime.screens.ContainerDocument`) shows only in
  INVENTORY_UI (`syncPresentation`, from `GameStateController.setState`): the recipe book over it hides it. The
  code-behind re-derives the legacy three-column layout (side columns' float cursors, unscaled widget fonts in
  `dpx`) from `ui.metrics()`. Contracts: `stonebreak:crafting` 1 (`crafting`, `craftOutput`, `.recipes`),
  `stonebreak:player.character` 1 (`character`: level/XP, HP/MP/SP, ability scores, each with its legacy text),
  `stonebreak:screen.inventory` 1 (`.tab {tab}`). Presses follow the legacy precedence in Lua: a plain left press
  with an empty hand on a tab (not the first) or a button runs it; anything else is a `panel` (on the columns or
  the strip) or `outside` press. Equipment, status and resistances stay placeholders, as in the legacy screen.
  Legacy renderer removed in #302.
- **Daedalus:** the tab strip is Inventory / Character / Talents (the sheet's Talents tab), centred as four slots.
  Contract `stonebreak:screen.inventory` 2 (`.tab {tab}`: character, talents). Re-frozen from the document with
  `InventoryFixtures.rects` as the rect oracle.
- **Gate:** `ui.fidelity.InventoryDocumentGateTest` (22 cases, `FLOAT_EXACT` + `EXACT`, 0 px) and
  `ui.inventoryScreen.core.InventoryDocumentInteractionTest` (a 25-step script incl. presses on the side columns
  and the tab strip: same inventory, grid, output, cursor stack and world drops after every step as the legacy
  pointer path; items conserved); lifecycle `InventoryDocumentLifecycleTest`.
### inventory-tooltip
- **Kind:** tooltip.
- **Owner:** `InventoryScreen.renderTooltipsOnly`, driven by `OR.renderInventoryTooltips` (OR:66-80). Gated off in RECIPE_BOOK_UI and WORKBENCH_UI.
- **Content:** `item.getName()` offset 15·s from the cursor (MTooltip, uiScale).
- **Fixtures:** none.

- **Fidelity:** `inventory/inventory-stocked-hover-main0_1920x1080_s1` `inventory/inventory-stocked-hover-hot2_1920x1080_s1` `inventory/inventory-stocked-hover-craft3_1920x1080_s1` `inventory/inventory-stocked-hover-output_1920x1080_s1` `inventory/inventory-stocked-hover-main4_1921x1081_s1_25`
- **Gate:** `ui.fidelity.InventoryDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#300; migrated, legacy removed in #302):** the document's router tooltip (`MTooltip`), shown at once
  (`ContainerDocument.SETTINGS`); its offset is now `Math.round(15 * scale)` in the engine painter, the legacy
  inventory/workbench rule. Hidden while a carried stack shows (engine rule). `InventoryScreen.renderTooltipsOnly`
  stands down while the document shows.
### dragged-item-layer
- **Kind:** overlay.
- **Owner:** `OR.renderDraggedItems` (OR:106-131). It calls `renderDraggedItemOnly` on the inventory (INVENTORY_UI only), the workbench and the furnace. The item is drawn at slotSize − 4 at the cursor, above all UI.
- **Custom draw:** 3D block icon with the `isDraggedItem` z-offset, which has no effect because depth is cleared per slot; or a Skija sprite.
- **Fixtures:** none.
- **Fidelity:** `furnace/furnace-lit_1920x1080_s1`
- **Gate:** `ui.fidelity.FurnaceDocumentGateTest` `ui.fidelity.InventoryDocumentGateTest` `ui.fidelity.WorkbenchDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#298; migrated, legacy removed in #302):** the furnace document carries its stack itself: a `DrawProvider`
  (`stonebreak:item-icon`, `params {insetPx: 2, countMarginPx: 2}`) on the cursor layer (`-sb-anchor: pointer`), bound
  to `carried` and shown only while it holds something, so it paints above the panel, slots and tooltip in the same
  Masonry paint (legacy order kept). Its icon is `slotSize - 4` centred on the pointer, as the legacy overlay drew it.
  While it shows, hover tooltips stay hidden (engine rule, `UiDocumentInstance.pointerGhostShown`), the legacy
  "no tooltip while dragging". `FurnaceScreen.renderDraggedItemOnly` stands down while the document shows. The
  inventory and workbench keep the legacy overlay until #300.

- **Migration (#300):** the inventory and workbench documents carry the stack the same way as the furnace
  (`stonebreak:item-icon` on the cursor layer, `carried`); their `renderDraggedItemOnly` stand down while the
  document shows.
### workbench
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.workbench.WorkbenchScreen` with `inventoryScreen.core.{WorkbenchController, WorkbenchInputManager}`, `handlers.WorkbenchDragDropHandler` and `renderers.WorkbenchRenderCoordinator`.
  - Per world (GS:115-122), never disposed.
- **Entry:** right-click a WORKBENCH block (`input/WorldMouseHandler.java:166-168`) → `GSC.openWorkbenchScreen` (:171-177). Requires PLAYING and not paused; sets WORKBENCH_UI (paused).
  - Binds `WorkbenchStateRegistry.getOrCreate(pos)` (persistent slots, issue #307).
- **Exits:** Escape → `handleCloseRequest`. Auto-abandons if the block breaks (`WorkbenchController.java:134-156`). Items left in the grid stay in the table.
- **Input (existing):** shift-click; output crafts; place; empty-hand click (inherited); right click single deposit; no right-drag.
  - **Polled twice per frame**: `MIR.pollInGame` (:228-231) whenever it is visible, plus IH:103-107 in WORKBENCH_UI. Safe today only because every handled branch consumes the press.
  - Invisible Sort, Craft All and tab hitboxes are still live. A tab click strands the workbench under CHARACTER_SHEET_UI.
- **Bindings/actions:** per-frame `encodeSlots` dirty check → `MultiplayerSession.sendWorkbenchSlots` with pre-echo reconciliation (`WorkbenchController.java:92-132`). Crafting is client-side.
- **Layout:** `InventoryLayoutCalculator.calculateWorkbenchLayout` (:271-337) × uiScale.
- **Draw:** only via `renderFullscreenMenus` (FR:408-413). Three phases, about 46 icons. **No hotbar or HUD in this state** (FR:372-374). The tooltip is drawn twice: in render, and again via OR:95-99.
- **Time:** update runs twice per frame (GL:134-141 + :189-192).
- **Fixtures:** `WorkbenchDragDropHandlerTest`, `blocks/workbench/*Test`, `PacketRoundTripTest`.
- **Notes:**
  - **Pickup hitboxes sit `slotPadding`·s px left of the drawn slots** (render :252,260 vs `InventorySlotManager` :29-58).
  - Quitting in WORKBENCH_UI loses the cursor stack.
  - Fixed in #300: a table abandoned (broken) while the recipe book was open over it left the game in WORKBENCH_UI
    with nothing drawn when the book closed; closing the book now returns to PLAYING when the screen it was
    opened over is gone (`GameStateController.closeRecipeBookScreen`, `RecipeBookReturnTest`).

- **Fidelity:** `workbench/workbench-empty_1920x1080_s1` `workbench/workbench-empty_1280x720_s0_75` `workbench/workbench-empty_3840x2160_s2` `workbench/workbench-empty_1921x1081_s1_25` `workbench/workbench-empty_800x600_s2` `workbench/workbench-stocked_1920x1080_s1` `workbench/workbench-stocked_1280x720_s0_75` `workbench/workbench-stocked_3840x2160_s2` `workbench/workbench-stocked_1921x1081_s1_25` `workbench/workbench-stocked-hover-main0_1920x1080_s1` `workbench/workbench-stocked-hover-hot2_1920x1080_s1` `workbench/workbench-stocked-hover-craft4_1920x1080_s1` `workbench/workbench-stocked-hover-output_1920x1080_s1` `workbench/workbench-empty-hover-recipes_1920x1080_s1` `workbench/workbench-stocked-hover-craftall_1920x1080_s1` `workbench/workbench-empty-hover-sort_1920x1080_s1` `workbench/workbench-stocked-hover-main4_1921x1081_s1_25`
- **Fixed before the migration (#300):** the pickup/right-click/shift hitboxes sat one `slotPadding` left of the
  drawn slots (one rule now: `InventoryLayoutCalculator.gridStartX`); quitting in WORKBENCH_UI lost the cursor
  stack (`WorldLifecycle.returnCraftingGridsToPlayer` now closes an open table or furnace first); input polled
  twice per frame (`MIR.pollInGame`) and `update` run twice; the tooltip drawn twice (FR + OR). The invisible
  tab hitboxes were already gone (#317). Regression: `ContainerSlotRulesRegressionTest`.
- **Migration (#300; migrated, legacy removed in #302):** shipped as `ui/documents/workbench.sbui` (`UI/stonebreak/ui/screens/workbench.omui`),
  the furnace pattern: `WorkbenchScreen` keeps the lifecycle and every rule, its presentation
  (`ContainerDocument`) shows only in WORKBENCH_UI (`syncPresentation`). The 3x3 grid and output are the
  `stonebreak:crafting` contract; Recipes / Craft All / Sort are `house_button`s whose presses follow the legacy
  precedence (only a plain left press with an empty hand runs a button; with a stack carried a button is bare
  panel). `item_slot` gained the `iconParams` param: the workbench and inventory pass `{}` (the provider's
  scaled inset and count margin, as these screens drew them); the furnace keeps its fixed 3 px / 2 px.
  Legacy renderer removed in #302.
- **Gate:** `ui.fidelity.WorkbenchDocumentGateTest` (18 cases, 0 px), `ui.inventoryScreen.core.WorkbenchDocumentInteractionTest`
  (23 steps incl. crafting batches onto the cursor, shift-crafting, Craft All, Sort, middle balance/sort,
  double-click gather), lifecycle `WorkbenchDocumentLifecycleTest`.
### furnace
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.furnace.FurnaceScreen` with `core.{FurnaceController, FurnaceInputManager, FurnaceLayout}` and `renderers.FurnaceRenderCoordinator`.
  - Per world (GS:118), never disposed. Bound to `game.getFurnaceRegistry().getOrCreate(pos)`.
- **Entry:** right-click a FURNACE block (`WorldMouseHandler.java:168-171`) → `GSC.openFurnaceScreen` (:189-195). FURNACE_UI is **unpaused**, unlike the workbench.
  - Dev hook `-Dstonebreak.autofurnace.ui`.
- **Exits:** Escape only (UTK:105-108). No auto-close when the block breaks, on distance or on death.
- **Input (existing):** polled once (IH:108-113).
  - Left picks or places a whole stack; outside the panel drops it.
  - Shift-click on furnace slots only.
  - Right takes one; right-drag deposits into main inventory only.
  - The fuel slot needs burn time > 0; the output slot rejects drops.
- **Bindings:** server-owned timers via `BlockStateS2C`, shown with no interpolation.
  - Edits → per-frame `encodeSlots` → `sendFurnaceSlots` (`FurnaceController.java:81-114`).
  - The UI's "lit" test is `isCooking() || fuelRatio>0`, while the block's `isLit()` is `burnTimeRemaining>0`.
- **Layout:** radial slots from `FurnaceLayout.compute` (:43-82) × uiScale. Halos and strokes are absolute px.
- **Draw:** only via `renderFullscreenMenus`. Three phases with no outer Skija frame. Crucible art (Hard visuals #9). Tooltip in its own pass. **No hotbar**, but the hotbar-item tooltip leaks in (OR:66-79).
- **Time:** `System.nanoTime` since a static `ANIM_EPOCH` (renderer :40,448-450). Since #296: `UiWallClock.seconds()`
  (pinnable).
- **Fixtures:** `FurnaceLayoutTest`, `PacketRoundTripTest`, `BlockLightSourceTest`. `ui/fidelity/LegacyFurnaceBaselineTest`
  (#296): pixel baselines with empty slots (block icons are GL, hard visual 2), lit vs unlit isolation, pinned-clock
  repeatability, renderer rects = the geometry oracle. Legacy capture for the #298 gate:
  `ui.furnace.core.LegacyFurnaceCapture` (variants `unlit`, `lit`, `lit-hover-<slot>`). SBO item sprites in slots follow
  the #330 rule (alpha, shared image): compare them, do not exclude them or reproduce the old black fill.
- **Fidelity:** `furnace/furnace-unlit_1920x1080_s1` `furnace/furnace-unlit_1280x720_s0_75` `furnace/furnace-unlit_3840x2160_s2` `furnace/furnace-unlit_1921x1081_s1_25` `furnace/furnace-unlit_800x600_s2` `furnace/furnace-lit_1920x1080_s1` `furnace/furnace-lit_1280x720_s0_75` `furnace/furnace-lit_3840x2160_s2` `furnace/furnace-lit_1921x1081_s1_25` `furnace/furnace-lit-hover-main0_1920x1080_s1`
- **Performance:** per frame about 40 `new MItemSlot`, Paint/Path objects and `encodeSlots` string building.
- **Notes:**
  - Fixed before the migration: closing while carrying a stack from a furnace slot lost it (#320); shift-click into a
    full inventory deleted the stack (#319).
  - Fixed in #298: closing with a carried stack that only partly fits the inventory added part of it and then dropped
    the **whole** stack (duplication); now only the rest is dropped (`FurnaceInputManager.intoInventoryOrWorld`,
    `FurnaceAbandonTest`). A furnace whose block disappears while its screen is open is abandoned like the workbench:
    the screen detaches from the dead state first (no edit or snapshot can reach it), the carried stack goes to the
    inventory (else the world), and the screen closes (`FurnaceController.abandonBrokenFurnace`). Legacy had no
    auto-close and let the player keep taking items the server had already dropped.
- **Migration (#298; migrated, legacy removed in #302):** shipped as `ui/documents/furnace.sbui` + shared component
  `ui/shared/stonebreak/ui/components/item_slot.omui`, authored over the Open Mason MCP in the project "Stonebreak Menus"
  (`UI/stonebreak/ui/screens/furnace.omui`, `UI/stonebreak/ui/components/item_slot.omui`). `FurnaceScreen` keeps the
  lifecycle (open at a block, Escape, FURNACE_UI, close puts the carried stack back) and every slot rule; its
  `Presentation` seam (`ui.furnace.FurnaceDocument`) opens the document as an `ownerPaints` screen painted where the
  legacy screen drew, with the legacy mouse poll, dragged-item overlay and renderer standing down while it shows.
  Legacy renderer removed in #302.
  - **Slots:** the `item_slot` component (reusable by inventory/workbench, #300) is an `ItemSlot` bound to a slot
    record (icon/count via `stonebreak:item-icon` with the legacy unscaled 3 px inset and 2 px count margin, tooltip =
    the record's name, selected-hotbar ring from `selected`). Its code-behind sends a press as
    `stonebreak:inventory.slot-press {slot, button, shift}` and a right-button sweep entering it as `slot-drag`; the
    screen's code-behind sends presses on the bare panel (`panel`, new address: a held stack goes back) or beyond it
    (`outside`), and every release (`slot-release`). So every click variant runs `FurnaceInputManager` at the slot.
  - **Crucible (hard visual 9):** host draw providers `stonebreak:furnace-crucible` (chutes + bowl, under the slots) and
    `stonebreak:furnace-progress` (rings, over them), painted by the same `CruciblePainter` as the legacy screen from
    `FurnaceLayout.around` the element's centre; `params` = the `furnace` record (contract 3 adds `cooking`, the legacy
    glow rule is `cooking || fuel > 0`). Skia only, so the editor preview draws them too.
  - **Layout:** constant authored geometry plus a code-behind `place()` that reproduces the legacy integer maths from
    `ui.metrics()` (tokens `round(K * s)`, truncating centring, the int-halved title band, the unscaled −20 px title
    offset), on a `-sb-pixel-grid: none` root; so it lands on the legacy pixels at every UI scale, not only the matrix.
  - Tooltips: the router's (`MTooltip`), shown at once (`FurnaceDocument.SETTINGS`, tooltip delay 0). Differences from
    legacy: the offset is `15 * uiScale` (legacy furnace: unscaled 15, legacy inventory: scaled); after a press the
    tooltip stays hidden until the pointer reaches another slot (router rule; legacy showed it again at once).
- **Gate:** `ui.fidelity.FurnaceDocumentGateTest` (all 10 committed cases at `FLOAT_EXACT` + `EXACT`: 0 pixels differ)
  and `ui.furnace.core.FurnaceDocumentInteractionTest` (a 19-step press/shift/right/middle/right-drag/panel/outside
  script: the same inventory, furnace slots, cursor stack and world drops after every step as the legacy pointer path,
  items conserved, and what the document shows equals the state). Live (`-Dstonebreak.autofurnace=3
  -Dstonebreak.autofurnace.ui=30`, rolled back vs not): the panels agree except icon pixels under count digits
  (atlas-rendered block icons vs direct GL) and the world behind the translucent panel.

### chest

- **Owner:** `com.stonebreak.ui.chest.ChestScreen` with `ChestController`, `ChestInputManager`, `ChestLayout` and the
  presentation `ChestDocument`.
- **Entry:** right-click a CHEST block (`WorldMouseHandler`) → `GSC.openChestScreen`. CHEST_UI is **unpaused**, like the
  furnace.
- **Status n/a:** born as a document (`ui/documents/chest.sbui`, derived from `furnace.sbui`'s source with
  `UiArchiveTool`: the crucible band replaced by a 9×3 `chest` grid bound to `stonebreak:chest` 1). There was never a
  legacy renderer to migrate from, so there is no fidelity baseline or MigrationGate; `ChestDocumentTest` opens the
  shipped document on a real `GameUiHost` and moves a stack through its slot addresses.

### runes

- **Owner:** `com.stonebreak.ui.runes.RuneScreen` with `RuneScreenController` (every rule; no GL) and the presentation
  `RuneDocument`, bound to `stonebreak:runes` 1 (`RuneContracts`).
- **Entry:** H (`UiToggleKeyHandler.pollRunePouchToggle`, the pouch only; G is now the cantrip cast key), an
  empty-handed right-click on a CAMPFIRE (`WorldMouseHandler`, may rest), or waking from a slept-through night
  (`Player.nightRestTick`, may rest) → `GSC.openRuneScreen`, Arcanists only. RUNES_UI is **unpaused**, like the chest;
  Escape and H close it.
- **Status n/a:** born as a document (`screens/runes.omui`, authored in Open Mason: tabs Pouch and Rest, fixed rows
  indexed into the `runes` root; spell slots fill themselves from the pouch, so the screen has no drag-and-drop; the
  Pouch tab's cantrip, `#cantrip`, is a drop-down: a click toggles the list through `.cantrip-list`, whose rows
  `#cant0..5` show every cantrip but the chosen one; a row picks that element through `.cantrip` {index} (free,
  anywhere) and closes the list). Since 2026-12-15 it wears the inventory-skin kit of the character sheet, workbench,
  chest and furnace (gold frame, `RUNES` plaque with the mana on it, sheet tabs above the frame, wells, stone buttons)
  and has no Close button. There was never a legacy renderer to migrate from, so there is
  no fidelity baseline or MigrationGate; `RuneDocumentTest` opens the shipped document on a real `GameUiHost`.

### recipe-book
- **Kind:** overlay (full panel over the hotbar).
- **Owner:** `com.stonebreak.ui.recipeScreen.RecipeScreen` with `core.*`, `input.{RecipeBookInputHandler, PopupInputHandler, SearchInputHandler}`, `logic.*`, `state.*` and `renderers.RecipeRenderCoordinator`.
  - Per world (GS:124-128); `dispose` has no callers.
  - `onOpen` reloads recipes. All state resets on open and close.
- **Entry:** only the "Recipes" button in the inventory or workbench → `GSC.openRecipeBookScreen` (:221-235) → RECIPE_BOOK_UI (unpaused). No key opens it.
- **Exits:** Escape (first in the chain, UTK:93-97) → `previousGameState`. No close button.
- **Input (existing):**
  - Mouse **polled twice per frame** (`MIR.pollInGame` :228-229 + IH:98-101). Clicks on the search field or empty space are not consumed and run twice (idempotent today).
  - Click priority: variant Prev/Next → categories → search focus → grid cell. Hit-tests use the **previous frame's** bounds.
  - Scroll: IH stores it; the screen drains it with `getAndResetScrollY`.
  - Text: `IH.handleCharacterInput`/`handleKeyInput` (PRESS/REPEAT). Append, Backspace, Enter unfocuses. No caret movement, paste or limit.
  - **Keys leak while typing** when opened from the workbench: "t" opens chat, "q" drops an item, F3–F8 fire (F6 spawns a cow).
- **Assets:** `/ui/recipeScreen/Elm_UI.sbt` (MTextureRegistry, tiled 4×); block and item icons.
- **Bindings:** `CraftingManager` recipes, de-duplicated by output; categories All/Building/Tools/Food/Decorative. Read-only, no packets. Smelting recipes are not shown.
- **Layout:** **ignores uiScale**. Panel `min(960, sw−80) × min(700, sh−80)` (`core/PositionCalculator.java:25-33`).
- **Draw:**
  1. Phase A, Skija: 0xE6 backdrop, panes.
  2. Phase B, GL: block icons with a raw `glScissor` for the grid (renderer :563-584).
  3. Phase B2: all sprites in **one shared Skija frame** (the anti-aliasing corruption fix, :179-193).
  4. Phase C: counts.
- **Time:** caret on `currentTimeMillis` (`MSearchField.java:77-78`). `update(dt)` ignores dt.
- **Fixtures:** `ItemCategoryMapperTest`, `PositionCalculatorTest`, `RecipeFilterServiceTest`, `RecipeSearchServiceTest`, `RecipeBookStateTest`.
- **Performance:** re-filters and copies the full list every render.
- **Fidelity:** `recipe-book/recipe-book-category_1280x720_s0_75` `recipe-book/recipe-book-category_1920x1080_s1` `recipe-book/recipe-book-category_1921x1081_s1_25` `recipe-book/recipe-book-category_3840x2160_s2` `recipe-book/recipe-book-category-empty_1280x720_s0_75` `recipe-book/recipe-book-category-empty_1920x1080_s1` `recipe-book/recipe-book-category-empty_1921x1081_s1_25` `recipe-book/recipe-book-category-empty_3840x2160_s2` `recipe-book/recipe-book-empty_1280x720_s0_75` `recipe-book/recipe-book-empty_1920x1080_s1` `recipe-book/recipe-book-empty_1921x1081_s1_25` `recipe-book/recipe-book-empty_3840x2160_s2` `recipe-book/recipe-book-hover-cat2_1920x1080_s1` `recipe-book/recipe-book-hover-cat2_1921x1081_s1_25` `recipe-book/recipe-book-hover-cell3_1920x1080_s1` `recipe-book/recipe-book-hover-cell3_1921x1081_s1_25` `recipe-book/recipe-book-hover-in0_1920x1080_s1` `recipe-book/recipe-book-hover-in0_1921x1081_s1_25` `recipe-book/recipe-book-hover-next_1920x1080_s1` `recipe-book/recipe-book-hover-next_1921x1081_s1_25` `recipe-book/recipe-book-hover-out_1920x1080_s1` `recipe-book/recipe-book-hover-out_1921x1081_s1_25` `recipe-book/recipe-book-hover-prev_1920x1080_s1` `recipe-book/recipe-book-hover-prev_1921x1081_s1_25` `recipe-book/recipe-book-scrolled_640x360_s1` `recipe-book/recipe-book-scrolled_801x451_s1_25` `recipe-book/recipe-book-search_1280x720_s0_75` `recipe-book/recipe-book-search_1920x1080_s1` `recipe-book/recipe-book-search_1921x1081_s1_25` `recipe-book/recipe-book-search_3840x2160_s2` `recipe-book/recipe-book-selected_1280x720_s0_75` `recipe-book/recipe-book-selected_1920x1080_s1` `recipe-book/recipe-book-selected_1921x1081_s1_25` `recipe-book/recipe-book-selected_3840x2160_s2` `recipe-book/recipe-book-variants_1280x720_s0_75` `recipe-book/recipe-book-variants_1920x1080_s1` `recipe-book/recipe-book-variants_1921x1081_s1_25` `recipe-book/recipe-book-variants_3840x2160_s2`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/recipe_book.sbui` (`UI/stonebreak/ui/screens/recipe_book.omui`); legacy renderer removed in #302. A `ContainerDocument` (tooltip delay 0) installed in `GameScreens`; shown on
  `RecipeScreen.onOpen`, hidden on close; painted where the legacy book drew (`RecipeScreen.render*`) right after publishing
  the book (the caret blinks on the wall clock), and the legacy tooltip pass stands down while it shows.
  - **Controller unchanged:** `RecipeScreen` keeps the lifecycle and the keyboard (search typing, Backspace, Enter, Escape
    deselects), the filters, the variation cycler and the scroll clamp. The legacy click rules are now addressed by target
    (`RecipeBookInputHandler.pressCategory/pressContent/pressVariant/wheel`).
  - **Pointer:** the document takes it (the legacy poll drains the wheel and stands down): one root `pointer-down`
    (left button) in the legacy precedence (variant Prev/Next, a category, then any other press focuses or unfocuses the
    search and selects the cell under it), and `wheel` (whole rows, `(int) dy`, clamped). A disabled Prev/Next falls
    through as a plain press, as in the legacy poll. Fixed by construction: presses hit the bounds drawn this frame (the
    legacy hit-tested the previous frame's), and a press runs once (the legacy poll ran twice per frame).
  - **Data:** `stonebreak:screen.recipe-book` 1 (`ui.runtime.contracts.RecipeBookContracts`): root `recipeBook` (categories,
    search text/placeholder/focus/caret, grid columns, detail flags and the variant label), collection `recipeGrid` (the
    rows the grid shows now, already scrolled and clamped, `tooltip` "Recipe: name"), root `recipeDetail` (`in0..in8`,
    `out`, each with its item name as `tooltip`). The window comes from `Services.screenSize` (the layout seams take it:
    `RecipeScreen.window/gridShape(w, h)`, `PositionCalculator.calculatePanelDimensions(w, h)`).
  - **Document:** the legacy layout in the code-behind (device px: the book never honoured the UI scale). The elm panes
    are the provider `stonebreak:elm-fill` (`ElmFill.paint`, shared with the legacy renderer), slots the `ItemSlot` widget
    over `stonebreak:item-icon` (`insetPx 3`, `countMarginPx 2`, `countSizePx 14`: fixed, like the legacy counts). Detail
    slots never hover (the legacy pane never fed them the pointer): their tooltips sit on a pickable box over a slot that
    ignores the pointer. The caret is a 2.5 px box after a hidden measuring copy of the text (approximates the legacy
    1.5 px non-AA stroke; not gated, it blinks on the wall clock). New engine piece: root `-sb-tooltip-offset` (ui-masonry;
    the book's tooltip sits 15 device px from the pointer at any scale, the container screens' `round(15 x scale)`).
  - The legacy renderer skips its GL block-icon pass when there is no block texture array (raster captures).
- **Gate:** `ui.recipeScreen.fidelity.RecipeBookDocumentGateTest` (38 cases: empty, selected, two variants, typed search,
  a category, an empty category at every standard viewport; a scrolled block table at 640x360@1 and 801x451@1.25; hovers
  over a category, a cell, a detail input, the output and both variant buttons at 1920x1080@1 and 1921x1081@1.25;
  geometry `FLOAT_EXACT`, pixels `EXACT`, 0 px; block icons are GL on both sides, so frames and counts are what is
  compared), `RecipeBookDocumentInteractionTest` (search focus/unfocus, cell select with variants, Next/Prev incl. a
  disabled Next, categories, wheel rows + clamp, refused while closed).

### recipe-book-tooltip
- **Kind:** tooltip. Owner: `RecipeScreen.renderTooltipsOnly` via `OR.renderRecipeBookTooltips` (OR:85-90).
- **Fixtures:** none.
- **Fidelity:** `recipe-book/recipe-book-hover-cat2_1920x1080_s1` `recipe-book/recipe-book-hover-cat2_1921x1081_s1_25` `recipe-book/recipe-book-hover-cell3_1920x1080_s1` `recipe-book/recipe-book-hover-cell3_1921x1081_s1_25` `recipe-book/recipe-book-hover-in0_1920x1080_s1` `recipe-book/recipe-book-hover-in0_1921x1081_s1_25` `recipe-book/recipe-book-hover-next_1920x1080_s1` `recipe-book/recipe-book-hover-next_1921x1081_s1_25` `recipe-book/recipe-book-hover-out_1920x1080_s1` `recipe-book/recipe-book-hover-out_1921x1081_s1_25` `recipe-book/recipe-book-hover-prev_1920x1080_s1` `recipe-book/recipe-book-hover-prev_1921x1081_s1_25`
- **Gate:** `ui.recipeScreen.fidelity.RecipeBookDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `recipe_book.sbui`: the router's pointer tooltip (delay 0) from the slots'
  `tooltip` ("Recipe: name" on grid cells, the item name on detail slots; empty slots show none), 15 device px from the
  pointer (`-sb-tooltip-offset`). Gate: the hover cases of `RecipeBookDocumentGateTest`.

### character-sheet
- **Kind:** screen.
- **Owner:** `com.stonebreak.ui.characterScreen.CharacterScreen` with `CharacterController`, `CharacterRenderCoordinator` and `renderers.{ClassesTabRenderer, SkillsTabRenderer, FeatsTabRenderer}` (+ Overview).
  - Per world (GS:113), never disposed. The active tab survives reopen.
- **Entry:** C (UTK:170-207, from PLAYING or INVENTORY_UI; closes the inventory first); inventory tabs; `GSC.openCharacterTab`. CHARACTER_SHEET_UI is unpaused.
- **Exits:** C, Escape (UTK:117-120), the "Inventory" tab.
- **Input (existing):**
  - Clicks polled once (IH:119-124). Right click is used only by the Feats level filter.
  - Scroll via IH:167-171: `offset += y×20`, which is the inverse of the recipe book and not scaled.
- **Assets:** ability icons via AbilityIconCache (`/ui/abilities/...`); REMOTE_PLAYER SBE.
- **Bindings/actions:** local `CharacterStats` mutators: ability scores, `spendCpOnAbility`, `investSkillPoint`, `acquireFeat`. No network.
- **Layout:** `TabStripLayout` tabs + a 600·s px panel. Tab content assumes about 480 px, but the panel is 504.
- **Draw:** one Skija frame, then the Overview 3D player preview in raw GL (Hard visuals #1). The hotbar is drawn after it (FR:376-381).
- **Time:** orbit on `getTotalTimeElapsed()`.
- **Fixtures:** none.
- **Notes:** `ClassesTabRenderer` uses a fixed `MButton[5]`.
  - More than 5 abilities throws (:291).
  - Stale hitboxes stay live.
  - "Spend N CP" spends 1.
  - `acquireFeat` ignores the level requirement.
- **Fidelity:** `character-sheet/character-sheet-classes-multi_1920x1080_s1` `character-sheet/character-sheet-classes-scrolled_1920x1080_s1` `character-sheet/character-sheet-classes-shown_1920x1080_s1` `character-sheet/character-sheet-classes-shown_1921x1081_s1_25` `character-sheet/character-sheet-classes_1920x1080_s1` `character-sheet/character-sheet-feats-filtered_1920x1080_s1` `character-sheet/character-sheet-feats-selected_1280x720_s0_75` `character-sheet/character-sheet-feats-selected_1920x1080_s1` `character-sheet/character-sheet-feats_1920x1080_s1` `character-sheet/character-sheet-hover-acquire_1920x1080_s1` `character-sheet/character-sheet-hover-cls1_1920x1080_s1` `character-sheet/character-sheet-hover-feat0_1920x1080_s1` `character-sheet/character-sheet-hover-general_1920x1080_s1` `character-sheet/character-sheet-hover-invest3_1920x1080_s1` `character-sheet/character-sheet-hover-invest3_1921x1081_s1_25` `character-sheet/character-sheet-hover-level_1920x1080_s1` `character-sheet/character-sheet-hover-mode1_1920x1080_s1` `character-sheet/character-sheet-hover-tab0_1920x1080_s1` `character-sheet/character-sheet-hover-tab1_1920x1080_s1` `character-sheet/character-sheet-hover-talent1_1920x1080_s1` `character-sheet/character-sheet-hover-train1_1920x1080_s1` `character-sheet/character-sheet-classes_1280x720_s0_75` `character-sheet/character-sheet-classes_1921x1081_s1_25` `character-sheet/character-sheet-classes_3840x2160_s2` `character-sheet/character-sheet-skills-weapons_1920x1080_s1` `character-sheet/character-sheet-skills_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/character_sheet.sbui`
  (`UI/stonebreak/ui/screens/character_sheet.omui`); legacy renderer removed in #302. A presented
  screen shown while the sheet is open in CHARACTER_SHEET_UI (`CharacterScreen.syncPresentation`, from
  `GameStateController.setState` and on every toggle), painted where the legacy sheet drew (under the HUD document's
  hotbar, as before) right after publishing the sheet; the legacy click poll and wheel stand down while it shows.
  - **Controller unchanged:** `CharacterScreen` and its tab renderers keep the stats, the class shown, both class
    scrolls (the ability list's clamp still uses the clip height, now set by the contract), the feat filters, selection
    and scroll. The press rules are addressed by target (`ClassesTabRenderer.selectClass/spend/scroll`,
    `FeatsTabRenderer.cycleLevel/toggleGeneral/selectFeat/acquire`, `SkillsTabRenderer.invest`,
    `CharacterRenderCoordinator.pressAbility/openInventory`); legacy quirks kept (Spend spends 1, Acquire ignores the
    level requirement and the button's look). Fixed by construction: stale and scrolled-out hitboxes no longer take
    presses.
  - **Data:** `stonebreak:screen.character-sheet` 1 (`ui.runtime.contracts.CharacterSheetContracts`): root
    `characterSheet` (tab, panel and the shared `TabStripLayout` strip, then one record per tab with what the legacy
    renderers derived: the Overview column split, level bar and xp text position, vitals; the class rows, wrapped
    description lines (`ClassesTabRenderer.wrap`), dirt pane and scrollbars; skill rows with their hint strip position;
    feat filter labels, rows, scrollbar and detail).
  - **Document:** the legacy scaled metrics (logical px = `k * scale`, `dpx` for the unscaled offsets). Providers
    `stonebreak:pips` (the HP hearts / MP diamonds, `CharacterRenderCoordinator.drawHeart/drawDiamond`),
    `stonebreak:ability-icon`, `stonebreak:entity-preview` (the Overview's orbiting player). New engine surfaces `dirt`,
    `tip-strip`, `filter-bar`.
- **Daedalus (Project-Daedalus, main #302 merge):** the branch's sheet merges Classes / Skills / Feats into one
  **Talents** tab (`rpg.TalentSubTab`) with an MTabBar of Class Abilities / Skills / Feats inside it: the strip is
  Inventory / Character / Talents on `TabStripLayout`'s four slots, the Talents panes sit 50 s lower (bar 16 s down, 28 s
  high, labels unscaled as MTabBar draws them) and their lists are 32 s shorter (`ClassesTab.SIDEBAR_CLIP_H` 388,
  `FeatsTab.LIST_H` 382, Acquire at 400, the skills hint at 450). Contract `stonebreak:screen.character-sheet` 2 (`tab`
  is the pane shown, `talents` bar, `.talent {sub}`). The frozen captures were re-frozen from the document after review,
  with the rects taken from `CharacterSheetFixtures.rects` (the branch legacy formulas) so `FLOAT_EXACT` still checks the
  document against an independent oracle.
- **Heracles (class talent trees, contract 3):** the Classes pane is now a talent tree. The sidebar doubles as
  the multiclass investment list (`<ranks>r`, `x<cost>` in orange when the class pays the multiclass penalty). Under
  the class description, the dirt pane has a two-line header (CP and this class's cost per rank, then the tier gates)
  and one scrolling list (`ListView`, unvirtualized, rows of their own height) of a Core section (the always-on core
  passive, then the core abilities) and three path sections of four nodes. Each node row carries a type badge, its
  name, `rank/max`, wrapped description lines, the lock reason (`CharacterStats.lockReason`) and a + button
  (on/off twins). The Skills pane has a General | Weapons toggle (`SkillsTab.Mode`). Weapons lists one row per
  `WeaponGroup` with its proficiency rank, the next rank's speed or its level gate, and Train (bought with WTP, not SP).
  The Overview's currencies gain `WTP`. Actions: `.spend {index}` is replaced by `.rank {key}` (id-based, so
  `ClassesTab`'s five-button cap is gone), plus `.skill-mode {mode}` and `.train {group}`. These are intended visual
  changes. The classes, overview and skills baselines were re-frozen from the document after review, with rects from
  `CharacterSheetFixtures.rects`, so `FLOAT_EXACT` still checks the document against an independent oracle (geometry
  changes are additive: `mode0/1`, `train<i>`). Pixel-identical cases (every Feats state) were left as they were.
  Character creation shows the starting WTP in its Skills header: three creation PNGs (`skills`,
  `skills-scrolled`, `hover-invest2`) were re-frozen alone, with no geometry change.
- **Heracles (Grim Dawn style class tree, contract 4, 2026-10-14):** the dirt pane's row list becomes the icon-grid tree
  shared with character creation (`ui.classTree.ClassTreeModel` under `classes.tree`, shown by `classes.hasTree`). The
  header is one CP line, and the tier gates move onto the mastery bar's notches. A press on a node (`.tn`) sends
  `.rank {key}` and focuses it. A pointer move sends `.hover {key}` (`""` off the nodes) and feeds the detail panel
  under the grid. The description ends in an ellipsis after three lines. The seven class-pane cases were re-frozen from
  the document, with no geometry change (the oracle is the sidebar).
  With path-granted abilities, the core abilities are lit or locked icons that take no rank, and each path row names
  the ability it grants. The class-pane cases were re-frozen again.
- **Gate:** `ui.characterScreen.CharacterSheetDocumentGateTest` (30 cases: classes-multi, skills-weapons and the
  mode / Train hovers added in Heracles; Overview at every standard viewport and
  busy (scores, xp, a feat); Classes empty / Berserker shown (also at 1921x1081@1.25) / Monk; Skills; Feats plain,
  selected (also at 1280x720@0.75), filtered; hovers over two tabs, a tile, [+], a class row, +1 SP (also at 1.25), a
  feat row, both filters and Acquire; geometry `FLOAT_EXACT`, pixels `EXACT`; the 3D preview is GL and absent on both
  raster sides), `CharacterSheetDocumentInteractionTest`.

### model-setup
- **Kind:** screen (Project-Daedalus only).
- **Owner:** `com.stonebreak.ui.modelSetup.ModelSetupScreen` over `world.generation.diffusion.tgmpipe.ModelSetup`.
  - The branch drew it with its own Skija renderer (`ModelSetupScreen.render`, deleted in the main #302 merge).
- **Entry:** after the intro, when `ModelSetup.shouldShowScreen()` (something to install or compile). Never otherwise.
- **Exits:** setup done (held 1.6 s, then the main menu), Continue / Continue without it, Escape (the menu; setup carries
  on in the background).
- **Layout:** a centred column: logo (84 s), title (30 s), subtitle (14 s), a steps panel (680 s wide at most, 54 s per
  step: status disc, title 17 s, detail 13 s, a bar under a measured running step), footer lines, buttons (280 x 44 s)
  90 s above the foot. Every length scales with the UI.
- **Fidelity:** `model-setup/model-setup-failed_1280x800_s1` `model-setup/model-setup-failed_1920x1080_s1` `model-setup/model-setup-hover-0-running_1920x1080_s1` `model-setup/model-setup-hover-1-failed_1920x1080_s1` `model-setup/model-setup-ready_1921x1081_s1_25` `model-setup/model-setup-running_1280x720_s0_75` `model-setup/model-setup-running_1920x1080_s1` `model-setup/model-setup-running_1921x1081_s1_25` `model-setup/model-setup-running_3840x2160_s2` `model-setup/model-setup-unavailable_1280x720_s0_75`
- **Migration (Daedalus):** `ui/documents/model_setup.sbui` (`UI/stonebreak/ui/screens/model_setup.omui` in the OM
  project "Stonebreak Menus Daedalus"), state document of MODEL_SETUP. Contract `stonebreak:screen.model-setup` 1
  (`ui.runtime.contracts.ModelSetupContracts`: the logo rect in the legacy float maths, steps, footer lines, buttons;
  `.press {id}`), provider `stonebreak:setup-icon` (the status discs; the spinner on the UI wall clock).
- **Gate:** `ui.modelSetup.ModelSetupDocumentGateTest` (10 cases, the legacy render test's four states, two hovers;
  `FLOAT_EXACT` + `EXACT`, 0 px, against captures frozen from the branch's legacy renderer before it was deleted),
  `ModelSetupDocumentTest`.

### save-changes
- **Kind:** dialog (Project-Daedalus only).
- **Owner:** `com.stonebreak.ui.saveChanges.SaveChangesDialog`; the session is `GameStateController`'s (snapshot on
  entering the inventory / character panel, `confirmSaveChanges` / `confirmDiscardChanges` / `cancelSaveChanges`).
  - The branch drew it with `SkijaSaveChangesDialogRenderer` (deleted in the main #302 merge).
- **Entry:** leaving the inventory / character sheet with unspent point allocations made since the panel opened.
- **Exits:** Yes (keep), No (revert), Escape (stay; `UiToggleKeyHandler`).
- **Layout:** a dim over the window, a 400 x 170 s stone panel centred, "Save changes?" 30 s accent, Yes / No 130 x 42 s.
- **Fidelity:** `save-changes/save-changes-hover-no_1920x1080_s1` `save-changes/save-changes-hover-no_1921x1081_s1_25` `save-changes/save-changes-hover-yes_1920x1080_s1` `save-changes/save-changes-plain_1280x720_s0_75` `save-changes/save-changes-plain_1920x1080_s1` `save-changes/save-changes-plain_1921x1081_s1_25` `save-changes/save-changes-plain_3840x2160_s2`
- **Migration (Daedalus):** `ui/documents/save_changes.sbui`, a modal menu painted in `FrameRenderer.renderModalMenus`'s
  stack order. Contract `stonebreak:screen.save-changes` 1 (`.yes`, `.no`, `.cancel`).
- **Gate:** `ui.saveChanges.SaveChangesDocumentGateTest` (7 cases, `FLOAT_EXACT` + `EXACT`, 0 px, against captures frozen
  from the branch's legacy renderer), `SaveChangesDocumentTest`.

### hotbar
- **Kind:** hud.
- **Owner:** `com.stonebreak.rendering.UI.components.MHotbarRenderer` (own MasonryUI) + state holder `com.stonebreak.ui.HotbarScreen`.
  - The live instance is in `InventoryRenderCoordinator.java:115`; the state lives in `InventoryController.java:33`.
  - The workbench and furnace instances, and `FurnaceController`'s HotbarScreen, are dead.
  - `rendering/UI/components/HotbarRenderer.java` is an empty file.
- **Entry:**
  - Drawn in PLAYING and PAUSED (inventory closed), under the recipe book, and after the character sheet (FR:353-389).
  - **Not** in FURNACE_UI, WORKBENCH_UI, FOCUS_BATTLE or menus.
- **Input (existing):**
  - Number keys 1–9, polled while held, PLAYING only (`input/HotbarSelector.java:20-26`).
  - Scroll in PLAYING (IH:143-178): **wheel up = next slot**.
  - `HotbarSelector` keeps its own index, never synced from `Inventory`.
- **Assets:** font; SBO item icons via `MTextureRegistry.getForSboItem` (state-aware, `hotbar/HotbarSlotRenderer.java:65-87`), the #330 slot-sprite rule; blocks via `block-icon-renderer`; other legacy items via ItemIconRenderer or a purple swatch.
- **Bindings:** `Inventory.getHotbarSlots()` and the selected index.
- **Layout:** `ui/hotbar/core/HotbarLayoutCalculator.java:59-88`: centred, `y = sh − bgH − 50·s`, slots 40/5 × uiScale.
- **Draw:**
  1. Phase A, Skija: background (`stoneSurface` r8), slots, selected ring, hearts, bars, gauges, dodge.
  2. Phase B: GL block icons.
  3. Phase C: counts.
- **Time:** none for the bar itself.
- **Fixtures:** `HotbarScreenTest` (9), `HotbarLayoutCalculatorTest` (12). No render tests.
- **Performance:** per frame 9 `new MItemSlot` plus gauge panels.
- **Notes:** `ui/hotbar/styling/HotbarTheme` colours are vestigial; colours are hard-coded in `HotbarSlotRenderer.java:27-32`.

- **Fidelity:** `hud/hud-full_1920x1080_s1` `hud/hud-full_1280x720_s0_75` `hud/hud-full_3840x2160_s2` `hud/hud-full_1921x1081_s1_25` `hud/hud-hurt_1920x1080_s1` `hud/hud-hurt_1280x720_s0_75` `hud/hud-hurt_3840x2160_s2` `hud/hud-hurt_1921x1081_s1_25` `hud/hud-hurt_800x600_s2`
- **Migration (#300; migrated, legacy removed in #302):** shipped as `ui/documents/hud.sbui` (`UI/stonebreak/ui/screens/hud.omui`): the
  hotbar, hearts, stamina/mana bars, class gauge, dodge indicator and the selected item's tooltip in one
  informational document (`DocumentScreen.Options.hud()`: HUD layer, never takes the cursor or the keyboard;
  every element `picking-mode: ignore`). `InventoryScreen` (which paints the hotbar) owns its presentation, shown
  wherever the legacy hotbar is drawn: PLAYING/PAUSED with the inventory closed, CHARACTER_SHEET_UI,
  RECIPE_BOOK_UI. Slots are plain `ItemSlot`s with `stonebreak:item-icon` (not the interactive `item_slot`); the
  engine `-sb-surface: hotbar` is the frame. Contract `stonebreak:hud` 1 (`hud`, `hearts`). The hotbar's own icon
  inset `max(2, ss/12)` (it parts from the container screens' `round(3 s)` at some scales, e.g. 0.85x and 1.8x) is
  set on the slots' provider `params` by the code-behind; counts use MFonts' half-pixel font grid in the provider,
  as every legacy slot did (both caught by the `kit` cases at 0.85x / 1.8x). Legacy renderer removed in #302.
- **Gate:** `ui.fidelity.HudDocumentGateTest` (21 cases, 0 px); input pass-through `ui.hotbar.HudDocumentInputTest`;
  per-frame cost `ui.hotbar.HudUpdateCostTest` (a bar changing every frame: about 0.23 ms mean; an unchanged frame
  republishes nothing).
- **Constrained cue (2026-12-20):** `stonebreak:hud` 3 adds root `constrained` (`ui.hotbar.core.ConstrainedCue`) for a player held in a Dire
  Vulture's talons: dimmed slots with `images/claw` on the selected one, a status chip, a shake and message per refusal, and
  `images/talons_{left,right}` in first person. Tests: `ConstrainedCueTest`, `ConstrainedHudTest`.
### hud-health-hearts
- **Kind:** hud. Owner: `rendering.UI.components.hotbar.HealthHeartsRenderer`, inside hotbar Phase A. Always shown with the hotbar.
- **Assets:** `/ui/shared/stonebreak/ui/hud/heart_{empty,half,full}.sbt` via MTextureRegistry (moved from `/ui/HUD/Health Icon/` in #300 so the document shares the file).
- **Bindings:** `player.getHealth()/getMaxHealth()`; 2 HP per heart; sprite thresholds 0.75 / 0.25 (:33-58).
- **Layout:** size snapped to an integer multiple of the texture near 28 px, **not uiScaled**; fixed 38 px gap; multi-row with 40 % overlap (:20-100).
- **Fixtures:** none.

- **Fidelity:** `hud/hud-full_1920x1080_s1` `hud/hud-hurt_1920x1080_s1` `hud/hud-hardy_1920x1080_s1`
- **Gate:** `ui.fidelity.HudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#300; migrated, legacy removed in #302):** `Image`s over the shared textures `stonebreak:ui/hud/heart_{full,half,empty}`
  (the `.sbt`s moved to `ui/shared/stonebreak/ui/hud/`, which the legacy renderer reads too: one file, one decode
  by content hash), `-sb-sampling: nearest-raw`; one row per heart from the `hearts` collection (`state`), placed
  by the code-behind with `HealthHeartsRenderer.heartRects`' rules (row compression, rows stacked upwards).
### hud-stamina-mana
- **Kind:** hud. Owner: `rendering.UI.components.hotbar.StaminaBarRenderer`.
- **Shown:** stamina when `maxStamina>0`; a mana bar for **Arcanist only** (:40-47).
- **Layout:** fixed 8 px tall, full hotbar width, 6 px above the hearts. Colours 0xDC50C850 and 0xDC3C78DC.
- **Fixtures:** none.

- **Fidelity:** `hud/hud-hurt_1920x1080_s1` `hud/hud-arcanist_1920x1080_s1` `hud/hud-arcanist_1921x1081_s1_25`
- **Gate:** `ui.fidelity.HudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#300; migrated, legacy removed in #302):** authored bars (background, bound fill, a centred 1 px rim child), anchored to
  `HealthHeartsRenderer.topRowY` of the planned rows; `hud.stamina`/`hud.mana` `{shown, fraction}`.
### hud-class-gauge
- **Kind:** hud.
- **Owner:** one `ClassGauge` per class (`RageGauge` Berserker, `QuarryGauge` Ranger, `ResonanceGauge` Arcanist, `DoubtGauge` Illusionist, `MomentumGauge` Rogue) drawn on a `GaugePanel`.
  - Only the gauge matching `getSelectedClassId()` draws (`MHotbarRenderer.java:131-136`).
  - Ability lines appear when `getSpentCp(key)>0`.
- **Assets:** `/ui/abilities/berserker/*.png` and `/ui/abilities/ranger/*.png` via AbilityIconCache.
- **Bindings:**
  - Berserker: rage tiers.
  - Ranger: quarry study pips, HP, reveal, snare, culling.
  - Arcanist: resonance pips and overload.
  - Illusionist: doubt.
  - Rogue: momentum pips and cooldowns.
- **Layout:** panel 190 px wide at `bgX + bgW + 12`, absolute px.
- **Performance:** `MomentumGauge` calls `String.format` every frame.
- **Fixtures:** none.

- **Fidelity:** `hud/hud-arcanist_1920x1080_s1` `hud/hud-arcanist_1921x1081_s1_25`
- **Gate:** `ui.fidelity.HudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#300; migrated, legacy removed in #302):** draw provider `stonebreak:class-gauge` (`ui.runtime.providers.ClassGaugeProvider`)
  over the same `ClassGauge` painters (params = the `hud` record, `classId`). Each gauge reads a dozen ability
  controllers and ability icons; it stays a provider until those publish a record of their own. Without a player
  (the editor preview) it draws nothing.
### hud-dodge-indicator
- **Kind:** hud. Owner: `rendering.UI.components.hotbar.DodgeIndicator`. Every class.
- **Layout:** 120 px panel left of the hotbar.
- **Bindings:** `player.getDodge().getCooldownProgress()`; label "Dodge" / "Dodge: Ready".
- **Fixtures:** none.

- **Fidelity:** `hud/hud-full_1920x1080_s1` `hud/hud-hurt_1920x1080_s1`
- **Gate:** `ui.fidelity.HudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#300; migrated, legacy removed in #302):** an authored label + bar (`hud.dodge {ready, fraction, text}`), unscaled panel
  geometry with the scaled meta font, as `GaugePanel` drew it.
### hotbar-item-tooltip
- **Kind:** tooltip.
- **Owner:** `rendering.UI.components.hotbar.HotbarTooltipRenderer` + `ui.HotbarScreen`.
- **Entry:** `Inventory.setSelectedHotbarSlotIndex` when the index changes and the slot is non-empty (`items/Inventory.java:613-626`). On world load only for a BlockType (`core/Game.java:228-236`).
- **Time:** 1.5 s shown, then a 0.5 s fade (`HotbarTheme.java:70-71`), ticked by `InventoryScreen.update(dt)`.
  - **Freezes half-faded under PAUSED** (GL:142-153).
  - Runs at double speed when the inventory is visible (double update).
- **Layout:** uiScaled box above the slot, clamped to the screen.
- **Draw:** **drawn twice per PLAYING frame**, by `InventoryRenderCoordinator.java:243-244` and OR:75-79. Its translucent fill double-blends.
  - Also leaks into FURNACE_UI with no hotbar under it.
- **Fixtures:** `HotbarScreenTest` (alpha logic).

- **Fidelity:** `hud/hud-tip_1920x1080_s1` `hud/hud-tip_1280x720_s0_75` `hud/hud-tip_3840x2160_s2` `hud/hud-tip_1921x1081_s1_25`
- **Gate:** `ui.fidelity.HudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Fixed before the migration (#300):** drawn twice per PLAYING frame (FR + OR; its translucent fill
  double-blended), leaked into FURNACE_UI, faded at double speed while the inventory was open (double update).
- **Migration (#300; migrated, legacy removed in #302):** part of the HUD document: `-sb-surface: panel-deep`, centred on the selected
  slot by a wide flex row, clamped to the window by the code-behind; `hud.tooltip {shown, text, alpha, slot}`
  from `HotbarScreen`. Differences: the fade is a group `opacity` (the legacy multiplied each colour's alpha, so
  overlapping strokes fade slightly differently mid-fade; identical at full opacity), and it is painted with the
  hotbar, under the chat, where the legacy overlay pass drew it above the chat. Measured at alpha 0.5 (fixture
  `fade`): about 2,400 px differ at 1x, worst channel delta 30 (the legacy text over the half-faded panel is
  more solid); not a gate case.
### crosshair
- **Kind:** hud.
- **Owner:** `com.stonebreak.rendering.UI.components.MCrosshairRenderer` (own MasonryUI), built in `UIRenderer.initializeSkijaRenderers` (`rendering/UI/UIRenderer.java:73-77`). Not disposed.
- **Entry:** PLAYING only, and only while the inventory, workbench and furnace are not visible (FR:337-351). Still shown with chat open.
- **Input:** none.
- **Bindings:** settings style (6 kinds), size 4–64, thickness 1–8, gap 0–16, opacity, RGB, outline (`config/Settings.java:39-48,350-379`).
  - Applied at startup by `core/bootstrap/CrosshairConfigurator` and on settings Apply (`SettingsManager.java:46-83`).
  - Outline thickness and colour exist only on the renderer and are not persisted.
- **Layout:** screen centre, absolute px, **not uiScaled**.
- **Time / sound / assets:** none.
- **Custom draw:** inverted DOT colours (Hard visuals #14). A Paint is allocated per primitive.
- **Fixtures:** `SettingsPersistenceTest` (fields only).
- **Fidelity:** `crosshair/crosshair-circle-plain_1920x1080_s1` `crosshair/crosshair-circle-plain_1921x1081_s1_25` `crosshair/crosshair-circle_1920x1080_s1` `crosshair/crosshair-circle_1921x1081_s1_25` `crosshair/crosshair-cross-plain_1920x1080_s1` `crosshair/crosshair-cross-plain_1921x1081_s1_25` `crosshair/crosshair-cross_1920x1080_s1` `crosshair/crosshair-cross_1921x1081_s1_25` `crosshair/crosshair-custom-circle_1920x1080_s1` `crosshair/crosshair-custom-circle_1921x1081_s1_25` `crosshair/crosshair-custom_1920x1080_s1` `crosshair/crosshair-custom_1921x1081_s1_25` `crosshair/crosshair-dot-plain_1920x1080_s1` `crosshair/crosshair-dot-plain_1921x1081_s1_25` `crosshair/crosshair-dot_1920x1080_s1` `crosshair/crosshair-dot_1921x1081_s1_25` `crosshair/crosshair-plusdot-plain_1920x1080_s1` `crosshair/crosshair-plusdot-plain_1921x1081_s1_25` `crosshair/crosshair-plusdot_1920x1080_s1` `crosshair/crosshair-plusdot_1921x1081_s1_25` `crosshair/crosshair-square-plain_1920x1080_s1` `crosshair/crosshair-square-plain_1921x1081_s1_25` `crosshair/crosshair-square_1920x1080_s1` `crosshair/crosshair-square_1921x1081_s1_25` `crosshair/crosshair-t-plain_1920x1080_s1` `crosshair/crosshair-t-plain_1921x1081_s1_25` `crosshair/crosshair-t_1920x1080_s1` `crosshair/crosshair-t_1921x1081_s1_25`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/crosshair.sbui` (`UI/stonebreak/ui/screens/crosshair.omui` in the
  OM project "Stonebreak Menus"); legacy renderer removed in #302. `ui.crosshair.Crosshair` (held by
  `UIRenderer`) is the presentation slot: `FrameRenderer.syncCrosshair` sets its visibility every frame by the legacy rule
  (PLAYING, no container screen open) and `UIRenderer.renderCrosshair` paints the document at the legacy crosshair's place
  in the HUD order, else falls back to `MCrosshairRenderer`. HUD layer, never takes input.
- **Data:** contract `stonebreak:crosshair` 1 (`ui.runtime.contracts.CrosshairContracts`): the *applied* configuration read
  from `MCrosshairRenderer` (style, size, thickness, gap, outline, outlineThickness, and the drawn `color`/`edge` with the
  opacity folded in via `MCrosshairRenderer.fillArgb/edgeArgb`, the one rounding rule for both paths).
- **Document:** eleven absolute device-pixel elements (`arm1-4` fills, `rim1-4` outlines, `ring`, `ring2`, `dot`) placed by
  the Lua code-behind from the record and `ui.metrics()` (re-placed on data change or resize). Strokes are
  `-sb-border-align: center` borders, which go through the same `drawRect`/`drawRRect`→`drawOval` path as the legacy
  strokes; paint order = legacy draw order (fills, then outlines, then rings, then the dot). The DOT inversion (Hard
  visual #14) is kept.
- **Legacy bug fixed:** a gap wider than the size (reachable from settings: size 4-64, gap 0-16, e.g. size 6 gap 16) made
  `MCrosshairRenderer` throw (`Rect.makeXYWH` negative width) every frame. Legacy `drawRects` now skips rects of no
  extent, matching the document, which draws no arm whose length is <= 0
  (`CrosshairDocumentGateTest.armsTheGapSwallowedAreNotDrawn`). Baselines `wide-gap` (nothing drawn) and `t-wide` (bar,
  no stem); `t-wide` is gated, `wide-gap` is not (no element left to compare geometry on).
- **Gate:** `ui.crosshair.CrosshairDocumentGateTest` (30 cases: 15 configurations x 1920x1080 and the half-pixel-centred
  1921x1081, geometry `FLOAT_EXACT` against `CrosshairFixtures.legacyRects`, pixels `EXACT`, 0 px); also
  `CrosshairContractsTest`, `CrosshairPresentationTest`. Live-verified in game (`-Dstonebreak.autoworld`).

### chat
- **Kind:** hud (closed feed + open panel).
- **Owner:** `com.stonebreak.ui.chat.ChatSystem` (one, from `core/Game.java:152`) with `chatSystem.{ChatMessageManager, ChatInputHandler, ChatCursorState, TextWrapper, ChatCommandExecutor}`.
  - Renderer `com.stonebreak.ui.chat.SkijaChatRenderer`, owned and disposed by UIRenderer.
  - Cleared on MAIN_MENU.
- **Entry:** T opens it in PLAYING, INVENTORY_UI (inventory hidden) or RECIPE_BOOK_UI (UTK:210-231). Escape closes. Opening and closing calls `MouseCaptureManager.forceUpdate`.
- **Input (existing), while open chat owns everything:**
  - Polled input skipped (IH:79-83); keys, chars, scroll and mouse all route to chat (IH:229-255, 149-153; UMR:58-60).
  - Text: printable ASCII 32–126, max 256; Tab autocomplete with ghost text; Ctrl+V/C (`ChatInputHandler.java`).
  - Mouse, in priority: scrollbar → emoji button → picker → tabs → command buttons (fills `"/cmd "` without executing) (`input/ChatInputRouter.java:39-182`).
  - Enter: `/` → executor; in a world → `MultiplayerSession.submitChat`; otherwise a local echo.
- **Assets:** font; emoji (row `chat-emoji-picker`). `[id]` tokens render inline at `20·s−4`.
- **Bindings:** 100 live and 20 history lines, **wrapped by 60 characters, not pixels** (`TextWrapper.java:11`).
- **Layout:** `Layout.compute` × uiScale (`SkijaChatRenderer.java:76-128`): 40 % of the width, bottom-left. Closed lines start at `h−30`, unscaled.
- **Time:** message fade is 10 s with the last 2 s fading, on **`System.currentTimeMillis`** (`ChatMessage.java:23,42`), so it keeps fading under pause. Caret blinks every 1.0 s on game dt.
- **Sound:** none.
- **Draw:** one Skija bracket, skipped when closed and empty. Stone panel, folder tabs, scrollbar, input box with h-scroll and ghost text, a procedural smiley button.
- **Fixtures:** `ChatMessageManagerTest`, `ChatInputHandlerTest`, `ChatCursorStateTest`, `TextWrapperTest`. Nothing for the renderer, router or executor.
- **Notes:**
  - **The tab hit-test uses unscaled 70 px tabs** (`ChatInputRouter.java:138-160`), while the renderer draws `80·uiScale`. This is wrong even at scale 1.
  - Custom alpha is squared (`SkijaChatRenderer.java:716-722`).
  - Escape that closes chat may also open pause in the same frame (stale edge tracker, UTK:76-91; inferred, verify in-game).
  - Commands that drive UI: `/battle [leave]`, `/battletest [reset|leave]` (`ChatCommandExecutor.java:26-43`).
- **Fidelity:** `chat/chat-closed_1920x1080_s1` `chat/chat-commands_1920x1080_s1` `chat/chat-ghost_1920x1080_s1` `chat/chat-long-input_1920x1080_s1` `chat/chat-open_1280x720_s0_75` `chat/chat-open_1920x1080_s1` `chat/chat-open_1921x1081_s1_25` `chat/chat-open_3840x2160_s2` `chat/chat-scrolled_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/chat.sbui` (`UI/stonebreak/ui/screens/chat.omui`); legacy renderer removed in #302. `ui.chat.ChatDocument` (held by `UIRenderer`) is shown in the HUD states
  (`FrameRenderer.syncCrosshair`) and painted where `SkijaChatRenderer` drew (`UIRenderer.renderChat`), after publishing
  the chat (lines fade on the wall clock); a closed chat with no lines paints nothing, as before.
  - **Controller unchanged:** `ChatSystem` keeps the keyboard (ASCII 32-126 editing, max 256, Tab completion + ghost,
    Ctrl+C/V, Enter, Escape), history, wrapping by 60 characters, commands and every timing. Unicode editing is not added:
    the game font has no fallback (documents' TextFields must stay `inputFilter: ascii`).
  - **Pointer:** the document takes it (the legacy `ChatInputRouter` mouse path stands down while it shows,
    `UiMouseRouter.chatDocumentShowing`): one root `pointer-down` handler in the legacy precedence (scrollbar track/thumb,
    emoji button, the open picker's star/cell/elsewhere-closes, tabs, command buttons) calls `stonebreak:chat.*` actions;
    a thumb drag follows `pointer-move` (`.scroll-to`, the legacy ratio and rounding). Wheel scrolling stays legacy.
    Fixed by construction: the tabs hit where they are drawn (the legacy hit-test used unscaled 70 px tabs vs 80 x scale
    drawn); the command buttons hit on the button only (legacy also took the 5 px gap below each).
  - **Data:** `stonebreak:chat` 1 (`ui.runtime.contracts.ChatContracts`): root `chat`, collections `chatLines` (bottom to
    top, already faded and coloured by `SkijaChatRenderer.argb/withAlpha`, with `runs` split at `[token]`s exactly as
    `drawMixedLine`) and `chatCommands`, root `emojiPicker`.
  - **Document:** layout in the code-behind (`Layout.compute` in device px). Lines are laid out upwards
    (`column-reverse`) so they paint bottom-up: a line's emoji reaches 1.1 px into the line above, whose backdrop covers
    it. Emoji (static and the animated GIF) are the provider `stonebreak:chat-emoji` (`MPainter.drawImage` of the legacy
    caches). The input scrolls by layout alone (a wide right-anchored row holding a line at least as wide as the area).
    New engine pieces: surfaces `folder-tab`, `folder-tab-active`, `input-well` and symbol `smiley` (the legacy renderer
    now draws through the same `MPainter.folderTab/inputWell` and `MSymbol.SMILEY`), and a `ListView` with an authored
    `overflow: visible` is a plain unclipped list (it always scrolled and clipped its rows' shadows and AA edges).
  - Known difference: with the caret blinked off and a long input, the legacy renderer hid a completion ghost whose start
    landed exactly on the area's right edge; the document clips it at the well instead (needs a long `/` command).
- **Gate:** `ui.chat.ChatDocumentGateTest` (16 cases: closed fading lines, open, scrolled history, commands tab,
  ghost text, long input, emoji picker with and without favorites/recents, at 1920x1080; open and picker at every
  standard viewport; geometry `FLOAT_EXACT`, pixels `EXACT`, 0 px), `ChatDocumentInteractionTest` (tabs at 1.5x,
  command fill, picker star/insert/close-on-other-press, track step and thumb drag, closed chat never takes the pointer).
  Live-verified (`-Dstonebreak.autoscreen=<s>:chat`).

### chat-emoji-picker
- **Kind:** dialog (popup).
- **Owner:** `com.stonebreak.ui.chat.emoji.EmojiPickerRenderer` + `ChatEmojiSystem`. Recents and favourites are kept in memory only, not persisted.
- **Input (existing):** star → favourite; cell → insert token; **any other click, including the panel's own padding, closes it** (`isPickerClick` is unused).
- **Assets:**
  - `/ui/textChat/emojiPNGS/{Banana,Sword,Swords_Crossed,Rage,Rampage,Skull_Crusher}.png`
  - `/ui/textChat/emojiGIFS/Problem.gif`
  - Static caches `EmojiImageCache` and `GifAnimationCache`, never closed.
- **Layout:** fixed 148 px, **not uiScaled**. Rows never wrap, so the 4-cell General row overflows by about 6 px.
- **Time:** GIF frame chosen by `currentTimeMillis % total` (`GifAnimationCache.java:27-43`).
- **Fixtures:** `EmojiAssetsTest` (ids and resources only).
- **Fidelity:** `chat/chat-picker-empty_1920x1080_s1` `chat/chat-picker_1280x720_s0_75` `chat/chat-picker_1920x1080_s1` `chat/chat-picker_1921x1081_s1_25` `chat/chat-picker_3840x2160_s2`
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/chat.sbui` (row `chat`): a panel of `ListView` sections (header,
  "None yet", an 8-column cell grid, separators) placed by the code-behind at the legacy fixed px; cells hover-light and
  their stars show favorite/hover/idle by class and `:hover`; GIF frames on the legacy wall clock. Any press that is not a
  star or a cell (the panel's padding included) closes it, as before.
- **Gate:** `ui.chat.ChatDocumentGateTest` (picker cases), `ChatDocumentInteractionTest`.

### debug-overlay
- **Kind:** overlay (F3).
- **Owner:** `com.stonebreak.ui.DebugOverlay` (`core/bootstrap/GameBootstrap.java:60`) with `ui.debug.{DebugInfoPanel, RamPanel, VramPanel, DebugDiagnostics, DebugFormat, GpuInfoProbe}`.
  - Cards share the `ui.debug.DebugPanel` base; `ui.debug.UiBudgetPanel` (#296) is the "UI Documents" card listing every live document's budget snapshot from `GameUiDiagnostics`.
  - Toggled by `GameDiagnostics.toggleDebugOverlay`.
  - Hidden on entering SETTINGS (GSC:114-119) and in `WorldLifecycle` (:85-89).
- **Entry:**
  - Rendered last in **every** state, including menus and FOCUS_BATTLE (FR:136, 453-464).
  - F3 is polled only in the in-game states via IH:92, not in battle, menus, or with chat open. It stays visible in a battle if it was on before.
- **F-keys (existing, `input/DebugKeyHandler.java:41-66`):**
  - F3 overlay
  - F4 leak analysis (console)
  - F5 perspective; Shift+F5 profiler
  - F6 spawn a cow
  - F7 save all, with chat feedback
  - F8 save diagnostics
- **Bindings:**
  - RAM and VRAM: MXBeans, `GpuMemoryTracker`, CEARL pressure, NVX/ATI.
  - Info panel: position, chunk, biome, noise fields, "Looking At" (its own 0.05-step ray, not the game raycast), FPS (60-frame mean), mesh, LOD, region and network stats.
  - "Path Visual: ON" is hard-coded.
- **Layout:** absolute px, 280 px columns. `MStatPanel` uses fixed font sizes. Not uiScaled.
- **Time:** wall-clock refresh: resource panels 250 ms, info panel 50 ms.
- **Fixtures:** none (`MPanelWidgetsRenderTest` covers the widget generically).
- **Performance:** a boxed `Float` FPS deque every frame.
- **Fidelity:** `debug-overlay/debug-overlay-cards_1920x1080_s1` `debug-overlay/debug-overlay-with-budgets_1280x720_s0_75` `debug-overlay/debug-overlay-with-budgets_1920x1080_s1` `debug-overlay/debug-overlay-with-budgets_1921x1081_s1_25` `debug-overlay/debug-overlay-with-budgets_3840x2160_s2`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/debug_overlay.sbui` (`UI/stonebreak/ui/screens/debug_overlay.omui`),
  an OVERLAY-layer document `DebugOverlay` owns (`sync()` every frame from `FrameRenderer.renderDebugOverlay`, so it opens and
  closes with F3 in every state, menus and battle included) and paints where the legacy cards were drawn (last); legacy renderer removed in #302.
  - **Redo (2026-12-03):** a modern overlay replaced the legacy `MStatPanel` look (re-frozen captures). Real fonts through
    document `font` dependencies (engine: `ResolvedUiAssets.typeface` / `UiPaintHost.typeface`, `UiTypefaces`; outline text
    is subpixel, anti-aliased, slight hinting): Roboto labels, JetBrains Mono values and titles, shared from
    `ui/shared/stonebreak/fonts/` (OFL 1.1, `OFL.txt`). Everything is in logical px, so it follows the UI scale (and text scale).
  - **Data:** `stonebreak:debug` 2 (`ui.runtime.contracts.DebugContracts`): root `debugFrame` (FPS = frames / time over
    0.5 s, frame ms, 1% low, max, a tone, and the newest 160 frame times for the graph; `ui.debug.FrameTimeHistory`,
    recorded every frame shown or not, published at 30 Hz) and collection `debugCards` of `ui.debug.DebugCard`s
    (column, title, bar with a fill tone, lines: sections or label/value rows with a value tone and an optional meter).
    Panels: `RamPanel` (Memory), `VramPanel` (Video Memory), `UiBudgetPanel` (UI Documents) at 4 Hz on the right;
    `DebugInfoPanel` at 20 Hz: Player, Terrain, World, Network (multiplayer), Perception (near aware mobs) on the left,
    Rendering and Graphics on the right. Cards are rebuilt, never mutated; publish compares by identity.
  - **Document:** a fixed frame panel (FPS, frame/1% low/max, a `Canvas` frame-time graph with 60 and 30 FPS lines) and a
    non-clipping `ListView` of content-sized cards that the code-behind stacks from their laid-out rects: left column
    under the frame panel, right column from the top-right, each wrapping into a further column inward at the bottom
    of the screen. Tones and meters are style classes; the palette lives in the sheet.
  - **Cost (2026-12-03):** a republish never runs Yoga. Every label whose text changes has a box its style fixes
    (engine: new text in such a box only repaints), values longer than the one-line column take a two-line row
    (Lua converter `is_wrap`; JetBrains Mono is monospaced), bars and meters are full-width fills slid by
    `translate-x`, and cards are placed by `translate`: all visual. Cards are published before the document opens,
    so its cold first layout builds them. Only structural changes (rows or cards appearing) relayout.
    `ui.debug.DebugOverlayUpdateCostTest` pins it (no tick pushes a record or re-measures; mean under 0.10 ms).
  - The F-keys (F3-F8, `DebugKeyHandler`) and the world wireframes (row `debug-world-wireframes`, world-render) are
    unchanged. Live: `-Dstonebreak.autoscreen=<s>:f3`.
- **Gate:** `ui.debug.DebugOverlayDocumentGateTest` (5 cases from `DebugOverlayFixtures`: a smooth and a hitchy frame
  graph, every card/line shape, the right column wrapping at 1280x720, at every standard viewport; panel geometry
  `FLOAT_EXACT`, pixels `EXACT`). Intended look changes re-freeze with `-Dstonebreak.ui.debug.refreeze=true`.

### debug-world-wireframes
- **Kind:** custom-renderer.
- **Owner:** `ui.debug.MobPathWireframeDrawer` (via `DebugOverlay.renderWireframes`) → `Renderer.renderEntityWireframe` (`rendering/Renderer.java:730-737`); `rendering.UI.rendering.DebugRenderer` (`cleanup` never called); `rendering.emitters.SoundEmitterRenderer` (VBO leaked).
- **Draw:**
  - Behaviour-coloured SBE wireframes; route lines lifted 0.25; goal crosses; yellow emitter triangles billboarded toward the **player position**.
  - Drawn after all UI, depth-tested against leftover default-framebuffer depth, so it shows through hotbar slots (depth cleared there) and is masked by the pause curtain.
- **Fixtures:** none.
- **Decision:** (#301) world-render. 3D debug geometry in world space (SBE wireframes, route lines, goal crosses, emitter billboards), depth-tested against the scene: it shows *where things are in the world*, which a 2D document cannot express. Stays in `Renderer`/`DebugOverlay.renderWireframes`; the F3 text cards are the `debug-overlay` row. The `DebugRenderer.cleanup` and `SoundEmitterRenderer` VBO leaks stay recorded under Known gaps.

### world-damage-numbers
- **Kind:** hud (world-space).
- **Owner:** singleton `rendering.UI.components.DamageNumberRenderer`; backend set at `Renderer.java:150`.
- **Entry:** PLAYING only (FR:301-303, 327-329). Spawned in `mobs/entities/LivingEntityCombat.java:86-90` (predicted raw amount for network shadows) and :110-113 (authoritative).
- **Layout:** projected `proj×view`, culled when behind or off-screen, no depth test. Font `min(28+1.5·dmg,44)`, not uiScaled.
- **Time:** `update(Game.getDeltaTime())` called **from the render path** (FR:328), so numbers freeze outside PLAYING. Life 0.75 s, screen-pixel gravity 640 px/s².
- **Critical hits (2026-12-19):** a `crit` marker (image `images/crit_burst`, half-size `half`, opacity `fraction`) right before its number, which is 1.35x larger and lives 1.1 s. Test: `DamageNumbersCritTest`.
- **Fixtures:** none.
- **Fidelity:** `world-hud/world-hud-mixed_1280x720_s0_75` `world-hud/world-hud-mixed_1920x1080_s1` `world-hud/world-hud-mixed_1921x1081_s1_25` `world-hud/world-hud-mixed_3840x2160_s2` `world-hud/world-hud-texts_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** the six world-space renderers became one document, `ui/documents/world_hud.sbui`
  (`UI/stonebreak/ui/screens/world_hud.omui`, OM project "Stonebreak Menus"); legacy renderer removed in #302.
  - **One selection rule:** each legacy renderer was split into `collect(vp, w, h, out)` (its unchanged selection,
    projection and styling, producing `rendering.UI.components.WorldMarker` records) and `paint(markers, w, h)` (its
    unchanged draw calls, now in `WorldMarkerPaint`); the stealth HUD into `StealthHudRenderer.state(player)` + `paint`.
    The document and the legacy path show the same collected markers, so the gate compares painting only.
  - **Owner:** `ui.worldHud.WorldHud` (held by `UIRenderer`), synced every frame by `FrameRenderer.syncCrosshair`
    (shown in PLAYING with a player); `FrameRenderer.renderWorldSpaceHud` advances the damage numbers (render path, as
    before) and calls `WorldHud.render`, which publishes `collect(...)` + the stealth state and paints the document right
    away (bindings apply in the paint's layout: never a frame behind the camera), else falls back to the renderers.
  - **Data / projection contract:** `stonebreak:world.hud` 1 (`ui.runtime.contracts.WorldHudContracts`): collection
    `worldMarkers` (identity `marker`; kind, x, y in device px, text, size, color, shadow, fraction, half) in paint
    order, and root `stealth`. Projection `WorldMarker.project`: player camera `proj x view`, culled behind the camera
    and outside `|ndc| <= 1`, **no occlusion** (markers read through terrain, as before). Republished only on change.
  - **Document:** a `ListView` row per marker; each part is placed from the row's anchor by authored offsets (prey
    diamond 14 dpx rotated 45, name 13 px above, health bar 11 px below; trap sized by `half`), text centred on its
    anchor with the baseline on it, at `dpx` sizes: these renderers never followed the UI scale (`MFonts.get` is
    unscaled; the old ledger note "font min(28+1.5 dmg, 44), not uiScaled" holds). New engine style
    `-sb-text-shadow-color` reproduces `drawCenteredStringWithShadow`'s per-marker shadow colours.
  - Awareness glyphs and name tags no longer open an empty Skija frame every PLAYING frame (legacy path too).
- **Gate:** `ui.worldHud.WorldHudDocumentGateTest` (10 cases: every kind, health/no health, arming/armed snares,
  damage fades and sizes, stealth states, the mixed frame at all standard viewports; anchors `FLOAT_EXACT`, pixels
  `EXACT`, 0 px; rows follow each published frame); `WorldMarkerProjectionTest`.

### world-quarry-markers
- **Kind:** hud (world-space), Ranger only.
- **Owner:** singleton `QuarryMarkerRenderer`.
- **Draw:** marked-prey diamond + name + HP bar within vision range; snare square (orange while arming, green when armed) (:64-135).
- **Fixtures:** none.
- **Fidelity:** `world-hud/world-hud-mixed_1280x720_s0_75` `world-hud/world-hud-mixed_1920x1080_s1` `world-hud/world-hud-mixed_1921x1081_s1_25` `world-hud/world-hud-mixed_3840x2160_s2` `world-hud/world-hud-prey-empty_1920x1080_s1` `world-hud/world-hud-prey_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** part of the world HUD document `ui/documents/world_hud.sbui`
  (`UI/stonebreak/ui/screens/world_hud.omui`), see row `world-damage-numbers`; legacy renderer removed in #302.
- **Gate:** `ui.worldHud.WorldHudDocumentGateTest` (0 px).

### world-doubt-markers
- **Kind:** hud (world-space), Illusionist only.
- **Owner:** singleton `DoubtMarkerRenderer`.
- **Draw:** "Doubt n/max", red when Bewildered (:50-84).
- **Fixtures:** none.
- **Fidelity:** `world-hud/world-hud-mixed_1280x720_s0_75` `world-hud/world-hud-mixed_1920x1080_s1` `world-hud/world-hud-mixed_1921x1081_s1_25` `world-hud/world-hud-mixed_3840x2160_s2` `world-hud/world-hud-texts_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** part of the world HUD document `ui/documents/world_hud.sbui`
  (`UI/stonebreak/ui/screens/world_hud.omui`), see row `world-damage-numbers`; legacy renderer removed in #302.
- **Gate:** `ui.worldHud.WorldHudDocumentGateTest` (0 px).

### world-enemy-awareness
- **Kind:** hud (world-space).
- **Owner:** singleton `EnemyAwarenessRenderer`.
- **Draw:** "?" amber when SUSPICIOUS, "!" red when ALERTED, "?" grey when SEARCHING, over entities of the **client** `Game.getEntityManager()`.
- **Notes:**
  - Network shadows never tick awareness; since #321 the server mob's state reaches them through `EntityAwarenessS2C`, so server mobs show their glyphs.
  - **Opens a Skija bracket every PLAYING frame** even with no glyphs (:52).
- **Fixtures:** none.
- **Fidelity:** `world-hud/world-hud-mixed_1280x720_s0_75` `world-hud/world-hud-mixed_1920x1080_s1` `world-hud/world-hud-mixed_1921x1081_s1_25` `world-hud/world-hud-mixed_3840x2160_s2` `world-hud/world-hud-texts_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** part of the world HUD document `ui/documents/world_hud.sbui`
  (`UI/stonebreak/ui/screens/world_hud.omui`), see row `world-damage-numbers`; legacy renderer removed in #302.
- **Gate:** `ui.worldHud.WorldHudDocumentGateTest` (0 px).

### world-player-nametags
- **Kind:** hud (world-space).
- **Owner:** singleton `PlayerNameTagRenderer`.
- **Draw:** `RemotePlayer` names within 48 blocks, 18 px white.
- **Entry:** gated by `Settings.playerNameTagsEnabled` (default true). Opens a bracket every PLAYING frame, even in singleplayer.
- **Fixtures:** none.
- **Fidelity:** `world-hud/world-hud-mixed_1280x720_s0_75` `world-hud/world-hud-mixed_1920x1080_s1` `world-hud/world-hud-mixed_1921x1081_s1_25` `world-hud/world-hud-mixed_3840x2160_s2` `world-hud/world-hud-texts_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** part of the world HUD document `ui/documents/world_hud.sbui`
  (`UI/stonebreak/ui/screens/world_hud.omui`), see row `world-damage-numbers`; legacy renderer removed in #302.
- **Gate:** `ui.worldHud.WorldHudDocumentGateTest` (0 px).

### stealth-hud
- **Kind:** hud (screen-space).
- **Owner:** singleton `StealthHudRenderer`.
- **Draw:** "STEALTH" (dim while entering, since #321) at a fixed y=64 top-centre, plus a 160×8 "Re-entry" cooldown bar. The doc comment claims "under the crosshair", which is wrong.
- **Bindings:** `player.getStealth()`.
- **Fixtures:** none.
- **Fidelity:** `world-hud/world-hud-cooling_1920x1080_s1` `world-hud/world-hud-entering_1920x1080_s1` `world-hud/world-hud-mixed_1280x720_s0_75` `world-hud/world-hud-mixed_1920x1080_s1` `world-hud/world-hud-mixed_1921x1081_s1_25` `world-hud/world-hud-mixed_3840x2160_s2` `world-hud/world-hud-stealth_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** part of the world HUD document `ui/documents/world_hud.sbui`
  (`UI/stonebreak/ui/screens/world_hud.omui`), see row `world-damage-numbers`; legacy renderer removed in #302.
- **Gate:** `ui.worldHud.WorldHudDocumentGateTest` (0 px).

### world-revealed-outline
- **Kind:** custom-renderer (UI-like world marker drawn in the 3D pass).
- **Owner:** `rendering/gameWorld/effects/WorldEffectsRenderer.java:79,243-281`.
- **Draw:** violet wireframe boxes for entities REVEALED by an Illusionist, with depth off, so visible through walls.
- **Fixtures:** none.
- **Decision:** (#301) world-render. Violet boxes around REVEALED entities' AABBs, drawn in the 3D pass with depth off (x-ray through walls by design): world-space geometry with perspective edges, not interface. Stays in `WorldEffectsRenderer`.

### effect-underwater-tint
- **Kind:** effect.
- **Owner:** `UnderwaterOverlayRenderer`, held by OR (`rendering.UI.components.OverlayRenderer`, OR:32-34). Updated **and** rendered in `OR.renderUnderwaterOverlay` (OR:138-148) at FR:158, before the HUD, in non-battle in-game states (PAUSED included).
- **Draw:** legacy immediate-mode GL (Hard visuals #10). RGB (0, 0.4, 0.8) at 0.3, fading 3 alpha/s, keyed on `player.isInWater()`.
- **Time:** `game.getDeltaTime()` from the render path.
- **Fixtures:** none.
- **Decision:** (#301) world-render. A camera effect: the whole view tinted while the player is in water, drawn under the HUD. It is how the world looks from inside water, not interface, so it stays host GL. The immediate-mode GL (Hard visuals #10) is renderer modernisation, not a UI migration.

### effect-dodge-vignette
- **Kind:** effect. Owner: `DodgeInvincibilityOverlay` (same path as underwater).
- **Draw:** warm-white edge band at 18 % of the min dimension, alpha 0.45, four gradient trapezoids, 10 alpha/s fade, keyed on `getDodge().isInvincible()`.
- **Fixtures:** none.
- **Decision:** (#301) world-render. A screen effect of the world pass, not interface: drawn by `OverlayRenderer` with the
  underwater tint and droplets (same immediate-mode GL path, same place in the frame, under the HUD), keyed on the dodge's
  i-frames. It stays with them; moving it would split one effect pass across two pipelines. The immediate-mode GL is
  renderer modernisation (Hard visuals #10), not a UI migration.

### effect-stealth-vignette
- **Kind:** effect. Owner: `StealthVignetteOverlay` (same path as underwater).
- **Draw:** black edge band at 30 % of the min dimension, alpha 0.85, four gradient trapezoids (the shared `EdgeVignette`
  the dodge flash also draws through), ~0.3 s fade in / ~0.15 s out, keyed on `getStealth().isStealthed()` (#321) —
  nothing during the entry delay.
- **Fixtures:** none.
- **Decision:** (#321) world-render, for the dodge vignette's reasons: a screen effect of the world pass drawn by
  `OverlayRenderer` under the HUD, beside the effects it shares a pipeline with.

### effect-screen-droplets
- **Kind:** effect. Owner: `ScreenDropletOverlay` (same path).
- **Draw:** 2–4 `GL_POINTS` with `POINT_SMOOTH`, 10–28 px, life 0.8–1.4 s, sliding 6 % of the height per second, spawned on `justEnteredWaterThisFrame()`.
- **Notes:** random spawn. Since #296 the `Random` comes from `UiWallClock.random()`, seeded while the clock is
  pinned (`-Dstonebreak.ui.pinclock=<s>[:<seed>]`), so spawns repeat in fixture runs.
- **Fixtures:** none.
- **Decision:** (#301) world-render. A lens effect of the camera surfacing from water, drawn under the HUD; not interface. Stays host GL with the underwater tint (same immediate-mode note).

### effect-pause-depth-curtain
- **Kind:** effect (depth-only).
- **Owner:** `rendering.pipeline.DepthCurtainRenderer` via `UIRenderer.renderPauseMenuDepthCurtain` (:176) → `OpenGLQuadRenderer` (FR:434).
- **Draw:**
  - Four depth-only quads over a hard-coded 520×450 rectangle, using the window size captured at construction.
  - Runs after the menu, so it only masks F3 wireframes.
  - Creates and deletes 4 VAOs and 8 buffers per paused frame.
  - With a null player it returns leaving `glColorMask(false)` set (:178-188).
- **Notes:** the other four curtain methods are dead. Candidate for deletion, which needs an explicit decision.
- **Fixtures:** none.
- **Decision:** (#301) world-render. A depth-only pass that draws no pixels: it masks the F3 world wireframes (`debug-world-wireframes`) behind the pause panel, so there is nothing to migrate; it lives and dies with those wireframes. The null-player `glColorMask` leak and the four dead curtain methods remain recorded above.

### battle-hud
- **Kind:** screen (HUD shell).
- **Owner:** `com.stonebreak.ui.focusBattle.FocusBattleScreen` + `SkijaFocusBattleRenderer` (one MasonryUI).
  - Created at GS:93.
  - `bind(view,input,layout,host)` resets everything (`FocusBattleScreen.java:119-138`); `unbind()` (:141-155); `cleanup()` from `GameShutdown.java:53`.
  - Bound by `FocusBattle.bindScreen` (`battle/stage/FocusBattle.java:426-429`) after the swirl, or at once on retry.
  - Interfaces: `BattleView` (read), `BattleInput` (commands), `BattleScreenHost`.
- **Entry:** `/battle` → `FocusBattle.start`, then `afterFieldFrame` → FOCUS_BATTLE (FR:166, 132). Ends via `end()` (:511-545): unbind, camera and FOV restore, `suppressHeldUiToggleKeys`, `closeFocusBattle`.
- **Input (existing):**
  - MIR:248-266 delivers only REPEAT/RELEASE for keys whose PRESS it saw; an unhandled Escape PRESS → pause. The `battleKeysDown` clear is lazy (next non-battle key event).
  - Chars and scroll swallowed. Clicks and moves are guarded (`FocusBattle.guardHud`/`guardHudInput` :288-319); an exception ends the battle.
  - No polling.
  - Precedence inside the screen is in `handleKeyInput` (:231-260). Confirm = Enter, KP_Enter, Space, E; directions = WASD and arrows (:344-356).
- **Layout:**
  - `FocusBattleLayout.effectiveScale = min(uiScale×max(1,min(w/1280,h/720)), min(w/1000,h/560))`, floor 0.1, pixel-snapped (:73-79).
  - Layer order is in `paintHud` (`SkijaFocusBattleRenderer.java:137-176`).
  - World anchors use `viewProjection = proj×cinematic view`, allocated per frame (FR:187-188).
- **Time:** C1 via `screen.update(dt)` inside `FocusBattle.step` (:463). Render is pure.
- **Sound:** BATTLE music only, no SFX.
- **Fixtures:**
  - `FocusBattleScreenInputTest` (36)
  - `FocusBattleHudRenderTest`, `FlowHudRenderTest`, `FlowSnapshotGalleryTest`
  - `FocusBattleLayoutTest`, `HudAnimatorTest`, `BattleMenuStateTest`, `BattleHelpTextTest`
  - `battle/stage/FocusBattleGuardTest`

  These are CPU-raster `BattleRasterFixture` tests with **relative** assertions and no golden images. PNGs are written only with `-Dstonebreak.{hud,flow,timed}.snapshots`.
- **Untested:** `FrameGrab`, `FocusBattle` orchestration, `MIR.routeBattleKey`, the FR battle paths, `BattleAutoScript`.
- **Performance:**
  - `FocusBattleLayout` rects are recomputed and a `new MMenuList` is allocated per call.
  - `MPainter.hudFrame` speckle draws up to 1200 rects (`MPainter.java:165,241-266`), unscaled.

- **Fidelity:** `battle-hud/battle-hud-menu_1920x1080_s1` `battle-hud/battle-hud-menu_1280x720_s0_75` `battle-hud/battle-hud-menu_3840x2160_s2` `battle-hud/battle-hud-menu_1921x1081_s1_25` `battle-hud/battle-hud-aiming_1920x1080_s1` `battle-hud/battle-hud-aiming_1921x1081_s1_25` `battle-hud/battle-hud-combo-parry_1920x1080_s1` `battle-hud/battle-hud-banner_1920x1080_s1` `battle-hud/battle-hud-intro-iris_1920x1080_s1` `battle-hud/battle-hud-intro-card_1920x1080_s1` `battle-hud/battle-hud-victory_1920x1080_s1` `battle-hud/battle-hud-victory_1280x720_s0_75` `battle-hud/battle-hud-defeat_1920x1080_s1` `battle-hud/battle-hud-victory-rising_1920x1080_s1` `battle-hud/battle-hud-telegraph_1920x1080_s1` `battle-hud/battle-hud-statuses_1920x1080_s1` `battle-hud/battle-hud-prompts_1920x1080_s1` `battle-hud/battle-hud-hover-row2_1920x1080_s1`
- **Migration (#301; migrated, legacy removed in #302):** shipped as `ui/documents/battle_hud.sbui` (`UI/stonebreak/ui/screens/battle_hud.omui`); legacy renderer removed in #302. `ui.focusBattle.BattleHudDocument` (a presented screen shown while the
  screen is bound) paints where `SkijaFocusBattleRenderer.render` drew, after `FocusBattleScreen.prepareFrame` (the
  cursor sync, the camera, the animator's scale, floater placement: shared by both paths) and publishing the HUD.
  - **Controller unchanged:** `FocusBattleScreen` keeps the keyboard in its strict precedence (the document takes no key,
    so `MenuInputRouter.routeBattleKey` stays the only route), the menu cursor, `HudAnimator`, every window's and layer's
    own state and C1 animation, and the gameplay rules. The pointer: the document's root forwards presses and moves in
    window pixels (`stonebreak:battle.pointer`, run under `FocusBattle.guardHud` as before) to the screen's legacy mouse
    rules; the legacy mouse handlers stand down while the document shows.
  - **Clocks (#295 follow-up):** the presentation sets the document's `battle` clock to C1 (`FocusBattleScreen.hudClock`,
    the sum of HUD update steps: slow motion and pauses shape it) and `battle.sim` to C2 (`BattleView.elapsedSeconds`)
    before every paint, so clips authored on them follow the battle; `HudShakeCompositeFixtureTest` pins an additive
    shake over a slide on `battle` against `HudAnimator`.
  - **Data:** `stonebreak:battle` 1 (`ui.runtime.contracts.BattleHudContracts`): root `battleHud`, each piece's rect this
    frame (`FocusBattleLayout`, moved by the animator's slides and shakes as the legacy renderer moved it), the submenu
    rect, whether the command window shows, and the help strip.
  - **Document:** the legacy `paintHud` stack: underlays, mode tag, enemy plate, help strip, party, command window,
    overlays, topmost. The help strip is the document's own (the `hud` surface, the line fitted with the game font by
    the host, the cross-fade in its colour); every other piece is the provider `stonebreak:battle-hud` over the
    screen's painters (`SkijaFocusBattleRenderer.paintGroup`, `FocusBattleScreen.paintPiece`) through a Masonry backend
    bound to the document's canvas (`BattleCanvasBackend`). Without a battle (the editor preview) it draws the still
    `BattleHudPreview` battle.
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (18 cases: the open menu at every standard viewport; the
  snapshot gallery's flow scenes (aiming with banner and floaters, Focus Combo with parry and heal, a banner, the intro
  iris and name card, victory and defeat panels, the rising panel), a telegraph, low HP with statuses, the timing ring
  and a hovered row at 1920x1080; aiming also at 1921x1081@1.25, victory at 1280x720@0.75; window rects
  `FLOAT_EXACT`, pixels `EXACT`; the first golden images of the battle HUD), `BattleHudDocumentInteractionTest`
  (hover selects, a press enters the target step, the result panel's Retry, keys left to the screen).
### battle-command-window
- **Kind:** hud.
- **Owner:** `ui.focusBattle.elements.CommandWindow` (two MMenuLists: root + Qi Arts submenu) + `BattleMenuState` cursor and target step.
- **Shown:** while `outcome==NONE`. Live vs veiled per `BattleHudRules.menuLive` (:19-24). `syncWindowOpen` resets the cursor on open/close edges, including from render.
- **Input (existing):**
  - Directions act on PRESS **and REPEAT**; confirm on PRESS only.
  - `needsTarget` commands (STRIKE, FLURRY, STUNNING_STRIKE, FOCUS_COMBO) enter the target step. Q cancels or opens pause at root.
  - Mouse: left press, rows first (`pointAtRow` uses rest rects without slide offsets); hover selects.
  - **In an unguarded parry, Space/E block while Enter selects** a command.
- **Bindings:** availability, focus ready/fraction, meditate charges, Qi. Dimming via `BattleHudRules.rowUsable`.
- **Actions:** `BattleInput.submit` / `confirmTarget`.
- **Time:** C1 (wake 0.15 s, submenu slide 0.10 s, cursor bob).
- **Fixtures:** `CommandWindowRenderTest`, `battle/CommandWindowTest`.

- **Fidelity:** `battle-hud/battle-hud-menu_1920x1080_s1` `battle-hud/battle-hud-menu_3840x2160_s2` `battle-hud/battle-hud-hover-row2_1920x1080_s1` `battle-hud/battle-hud-aiming_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `command` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
  Pointer: the document forwards presses and moves to the screen's rules (`stonebreak:battle.pointer`), so rows, hover and the target step behave as before.
### battle-party-status
- **Kind:** hud.
- **Owner:** `ui.focusBattle.elements.PartyStatusWindow` (MGauge hp/atb/focus, MPipRow qi, MChipRow) + `StatusChips` (cached MBadges).
- **Bindings:** monk HP (red at ≤25 %), Qi, ATB, focus, statuses, queued surge. Chip timers show `ceil(remaining)` seconds on C2.
- **Time:** fills on C2; ghost trail, flashes and pip pops on C1. `DamageDealt`, `TurnReady` and `FocusFull` events.
- **Fixtures:** `PartyStatusWindowRenderTest`.

- **Fidelity:** `battle-hud/battle-hud-menu_1920x1080_s1` `battle-hud/battle-hud-statuses_1920x1080_s1` `battle-hud/battle-hud-aiming_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `party` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-help-strip
- **Kind:** hud.
- **Owner:** `ui.focusBattle.elements.HelpStrip` (stateless) + `BattleHelpText.lineFor`.
- **Content:** precedence intro > result > prompt hints > menu line or unavailability reason.
- **Time:** cross-fade out 0.07 s / in 0.14 s on C1.
- **Notes:**
  - Avoids "(" and ")" because the font renders them like letters (`BattleHelpText.java:68`).
  - "Space" is hard-coded in `BLOCK_HINT`.
- **Fixtures:** `BattleHelpTextTest`, `EnemyPlateRenderTest`.

- **Fidelity:** `battle-hud/battle-hud-menu_1920x1080_s1` `battle-hud/battle-hud-menu_3840x2160_s2` `battle-hud/battle-hud-aiming_1920x1080_s1` `battle-hud/battle-hud-prompts_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** the document's own element in `ui/documents/battle_hud.sbui`: the `hud` surface at the
  strip's rect (moved with the bottom HUD), the line fitted by the host with the game font (`MFonts.fit`, as
  `HelpStrip.render`), its baseline `MPainter.baselineFor`, its colour the animator's cross-fade (`MColor.fade`), drawn
  with the faded house shadow (`MPainter.drawText`); hidden for an empty line. The text still comes from
  `BattleHelpText` (the animator names the outgoing line during the fade).
### battle-enemy-plate
- **Kind:** hud.
- **Owner:** `ui.focusBattle.elements.EnemyPlate` (MGauge HP, `MCastBar`, MChipRow).
- **Bindings:** without a telegraph, the archon ATB. With a telegraph, an elapsed/impact timeline, the parry window, and the label PARRY / BLOCK / CANCELLED (`cancelled` is reserved and always false).
- **Time:** fill and window marker on C2 (synced with the parry brackets via `TimedLayout.parryTimeline`); pulse and ghost on C1.
- **Fixtures:** `EnemyPlateRenderTest`, `MCastBarTest`.

- **Fidelity:** `battle-hud/battle-hud-menu_1920x1080_s1` `battle-hud/battle-hud-telegraph_1920x1080_s1` `battle-hud/battle-hud-aiming_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `enemy` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-mode-tag
- **Kind:** hud. Static `MBadge("ACTIVE")` (`SkijaFocusBattleRenderer.java:63-64`). Bound to nothing, no animation.
- **Fixtures:** `EnemyPlateRenderTest`.

- **Fidelity:** `battle-hud/battle-hud-menu_1920x1080_s1` `battle-hud/battle-hud-menu_1280x720_s0_75`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `mode` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-action-banner
- **Kind:** overlay. Owner: `ui.focusBattle.elements.ActionBanner` (MBanner).
- **Shown:** on `ActionStarted`, held while the actor acts, suppressed in INTRO.
- **Time:** C1: drop 0.12 s, min hold 0.9 s, fade 0.25 s.
- **Fixtures:** `ActionBannerTest`, `MBannerTest`.

- **Fidelity:** `battle-hud/battle-hud-banner_1920x1080_s1` `battle-hud/battle-hud-aiming_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `overlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-target-cursor
- **Kind:** overlay. Owner: `ui.focusBattle.elements.TargetCursor`.
- **Shown:** during targeting while the menu is live. `place()` is the single geometry source for paint and hit-test.
- **Layout:** `MWorldMarker.project` of the archon at 0.75 height through the last render's viewProjection. Pinned to the plate when off-screen or hidden by the HUD band.
- **Time:** bob `sin(t*7)` on C1.
- **Input:** a click on the body, hand or tag confirms the target.
- **Fixtures:** `FlowHudRenderTest`, `MWorldMarkerTest`.

- **Fidelity:** `battle-hud/battle-hud-aiming_1920x1080_s1` `battle-hud/battle-hud-aiming_1921x1081_s1_25`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `overlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
  A press on the body, hand or tag still confirms through `TargetCursor.place` (the screen's rule).
### battle-floaters
- **Kind:** overlay. Owner: `ui.focusBattle.elements.BattleFloaters` (MFloatingText, cap 24).
- **Content:** damage, crit, BLOCK, PARRY!, heals, Qi, FOCUS MAX, statuses, rejection reasons.
- **Layout:**
  - **The screen position is locked at the first render after the event**, then moves in screen space only (`resolvePending` :209-225).
  - Pending floaters depend on render following the tick.
- **Time:** C1, deterministic lanes.
- **Fixtures:** `BattleFloatersTest`, `MFloatingTextTest`.

- **Fidelity:** `battle-hud/battle-hud-aiming_1920x1080_s1` `battle-hud/battle-hud-combo-parry_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `overlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
  Floaters still lock their screen position at the first frame after the event: `FocusBattleScreen.prepareFrame` (both paths) resolves them before the document paints.
### battle-timing-ring
- **Kind:** overlay (Flurry prompt). Owner: `ui.focusBattle.timed.TimingRingOverlay` via `TimedInputLayers`.
- **Geometry is gameplay** (`TimedLayout.ringScaleAt` :77): radius is exactly 1.0 at the perfect midpoint; bands = press windows; anchored at the archon chest.
- **Time:** radius and bands on C2. The PERFECT/GOOD/MISS burst and judder `sin(age*70)` on C1. Slow-motion splits the two.
- **Input:** confirm PRESS or any left click → `pressConfirm`. The hint "SPACE Confirm" is hard-coded.
- **Fixtures:** `TimingRingOverlayTest`, `TimedLayoutTest`, `battle/timed/TimingRingTest`.
- **Shared draw helpers:** `ui.focusBattle.timed.TimedMotion` (normalised-time easing shapes, no clock) and `TimedStrokes`, used by this row, `battle-parry-overlay` and `battle-screen-fx`; they migrate with whichever of those moves first.

- **Fidelity:** `battle-hud/battle-hud-prompts_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `overlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-parry-overlay
- **Kind:** overlay. Owner: `ui.focusBattle.timed.ParryOverlay`, anchored on the monk torso.
- **Draw:** brackets shut exactly at `windowStart` (C2). Glow `sin(t*30)` on C1. PARRY full-screen flash 0.32 + ring 0.25 s; BLOCK shield 0.45 s; TOO EARLY 0.5 s.
- **Fixtures:** `ParryOverlayTest`, `battle/timed/ParryWindowTest`.

- **Fidelity:** `battle-hud/battle-hud-combo-parry_1920x1080_s1` `battle-hud/battle-hud-telegraph_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `overlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-combo-strip
- **Kind:** overlay. Owner: `ui.focusBattle.timed.ComboStripOverlay` (MPromptStrip), fed from the `TimedInputState` snapshot.
- **Draw:** arrow symbols plus hard-coded W/A/S/D; stamps; an "n HITS" counter that counts Impacts; timer `1−stepElapsed/stepDuration` (C2).
- **Time:** slide, hold, FLAWLESS and stamp pops on C1.
- **Input:** direction PRESS only; mouse inert.
- **Fixtures:** `ComboStripOverlayTest`, `battle/timed/ComboStringTest`.

- **Fidelity:** `battle-hud/battle-hud-combo-parry_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `overlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-screen-fx
- **Kind:** effect. Owner: `ui.focusBattle.timed.ScreenFxLayer` + `MScreenFx`.
- **Draw:**
  - Stacked vignettes (low-HP heartbeat at 1–2.6 Hz, frost corner crystals as hand-drawn paths, focus aura) capped together.
  - Crit flash 0.18 s; defeat grey wash over 2.5 s; 11 % letterbox in INTRO and the victory hold.
- **Time:** C1.
- **Performance:** `Shader.makeRadialGradient` per call per frame (`MScreenFx.java:147`).
- **Fixtures:** `ScreenFxLayerTest`, `MScreenFxTest`.

- **Fidelity:** `battle-hud/battle-hud-statuses_1920x1080_s1` `battle-hud/battle-hud-intro-iris_1920x1080_s1` `battle-hud/battle-hud-defeat_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `underlays` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-encounter-card
- **Kind:** effect. Owner: `ui.focusBattle.elements.EncounterTransition`, topmost layer.
- **Shown:** armed when the first update sees INTRO; replays on retry.
- **Draw:** white flash 0.3 s, iris wipe 0.8 s; name card from 1.7 to 3.2 s (uppercase, letter-spaced, rule unfold, subtitle); "SPACE Skip" hint.
- **Time:** C1. The card is timed to the camera intro shot by **hard-coded constants only** (`CARD_IN_SECONDS=1.7`).
- **Fixtures:** `EncounterTransitionTest`.

- **Fidelity:** `battle-hud/battle-hud-intro-iris_1920x1080_s1` `battle-hud/battle-hud-intro-card_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `topmost` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
### battle-encounter-swirl
- **Kind:** effect. Owner: `ui.focusBattle.intro.EncounterSwirl` (one per FocusBattle) + `FrameGrab`.
- **Entry:** `FocusBattle.afterFieldFrame` (:171-196) → `FrameGrab.backBuffer`: synchronous `glReadPixels` of GL_BACK, CPU flip, alpha forced to FF (`FrameGrab.java:21-45`) → `swirl.begin`.
- **Draw:** painted by `FocusBattle.renderEncounterTransition` (:331-347) in the HUD's MasonryUI frame.
  - Runtime SkSL effect with 10 taps per pixel, compiled lazily on the first paint (a hitch).
  - Fallback is nine rotated copies.
  - The world is still rendered underneath, fully covered.
- **Time:** C1, 1.6 s. The sim, camera and HUD binding wait.
- **Input:** the screen is unbound, so the MIR Escape fallback opens pause and the swirl freezes.
- **Fixtures:** `EncounterSwirlTest` (timeline, SkSL and null-still paths on CPU raster). `FrameGrab` is untested.

- **Decision:** (#301) world-render. A camera/screen effect of the world view, not UI: the last field frame grabbed from
  the back buffer (`FrameGrab`) twisted to white by an SkSL effect, painted by `FocusBattle.renderEncounterTransition`
  over scene and HUD before the battle (and its HUD document) is bound. It stays in the renderer.
### battle-result-panel
- **Kind:** dialog. Owner: `ui.focusBattle.elements.ResultPanel` (MResultCard: stats plus Retry / Explore arena / Return to world).
- **Timing:** rises after 4.0 s (victory) or 2.0 s (defeat) over 0.45 s; interactive only at full rise; 1 s count-up after it seats; the Time stat from C2 `elapsedSeconds`. Input is gated on the C1 HUD clock (anti-mash).
  - The 4 s victory hold has **three independent C1 accumulators**: `HudAnimator.endAge`, `TimedInputState.victoryHold` and `ResultPanel.delayFor`.
- **Input (existing):** directions PRESS + REPEAT (wrapping); confirm PRESS; mouse via the static `GEOMETRY` card (`synchronized buttonAt`); Escape pauses.
- **Actions:** `retry`, `exploreArena` (free roam with the normal HUD), `returnToWorld` (+ `BattleTestSession.leave`).
- **Fixtures:** `ResultPanelTest`, `MResultCardTest`.

- **Fidelity:** `battle-hud/battle-hud-victory_1920x1080_s1` `battle-hud/battle-hud-victory_1280x720_s0_75` `battle-hud/battle-hud-defeat_1920x1080_s1` `battle-hud/battle-hud-victory-rising_1920x1080_s1`
- **Gate:** `ui.focusBattle.fidelity.BattleHudDocumentGateTest` (the parent screen's gate; its cases include this element, #302).
- **Migration (#301; migrated, legacy removed in #302):** part of `ui/documents/battle_hud.sbui`; drawn by its painter (through the `stonebreak:battle-hud` provider) through the `stonebreak:battle-hud` provider piece `topmost` (`FocusBattleScreen.paintPiece`); its state and C1 animation stay in the screen, the document places, moves and stacks it. Replacing the painter with document widgets is follow-up work; the gate holds it either way.
  Its buttons are pressed through the document's pointer forward (`ResultPanel.buttonAt`, interactive only once risen, as before).
### skija-ui-backend
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.UI.backend.skija.SkijaUIBackend` + `SkiaContext`, built and initialised in `Renderer.java:137-146`.
  - Init failure is logged and the game continues, with no UI.
  - Disposed in Renderer cleanup together with `MTextureRegistry.disposeAll`.
- **Assets:** `Minecraft.ttf`, `Dirt.png`, `Stonebreak_Logo.png` (SUB:40-42).
- **Notes:**
  - Owns render-target selection: it always wraps framebuffer 0, which is the #286 split point.
  - `restoreGLDefaults` is the guard against the 2026-08-22 sampler-leak terrain-smear bug (SC:84-135); it must survive any port.
  - Skija is the subclass seam for the headless tests.
- **Performance:** a normal PLAYING frame does at least 5 sequential full flushes (crosshair, hotbar A, hotbar C, enemy awareness, name tags), about 10–13 when busy. Each resets 16 texture units.
- **Fixtures:** `RasterUiFixture`, `BattleRasterFixture` (CPU raster substitutes).
- **Decision:** (#301) retained-bridge. It is the document host's GPU backend, not a surface: `SkijaUIBackend` = engine `GpuMasonryBackend` + menu assets (#286), and every document paints through it (`UiRenderTarget.gameWindow`, `restoreGLDefaults` sampler guard kept). Legacy screens share it until they retire.

### masonry-ui-kit
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.UI.masonryUI.*`:
  - `MasonryUI` (per-screen facade + overlay queue)
  - `MPainter` (stoneSurface, panel, hudFrame noise)
  - `MStyle`, `MFonts`, `MGlyphs`, `MSymbol`
  - widgets: MButton, MDropdown, MSlider, MToggle, MTextField, MSearchField, MScrollContainer/MScrollMath, MTabBar, MCategoryButton, MItemSlot, MEquipSlot, MTooltip, MStatPanel, MStatRow, MVitalBar, MProgressBar, MSectionHeader, MIconButton, MBadge, MChipRow, MClipboard, MColor, MKeyHint, MPipRow, MGauge, MMenuList, MCastBar, MBanner, MFloatingText, MPromptStrip, MResultCard, MScreenFx, MWorldMarker
- **Game coupling (#286 decoupling list):**
  - `MWidget`, `MFonts` and `MTooltip` read `Settings.getUiScale()`.
  - `MTextureRegistry` reads ItemRegistry and SpriteVoxelizer.
  - Widgets import the `ui.startupIntro.tween` easing functions.
- **Battle-only widgets:** MScreenFx, MWorldMarker, MFloatingText, MCastBar, MResultCard, MPromptStrip, MBanner, MKeyHint, MPipRow, MChipRow, MMenuList, MGauge.
- **Fixtures:** 24 `M*Test` classes in `test/.../rendering/UI/masonryUI/` (render, raster and interaction).
- **Decision:** (#301) retained-bridge. The Masonry kit moved to the engine (`ui/masonry`, #286) and is the widget implementation documents paint with (`UiPainter`, `MasonryContentMeasurer`); the game-side `rendering.UI.masonryUI` remnants are facades. Legacy-only widgets retire with the last screen that uses them.

### mtexture-registry
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.UI.masonryUI.textures.MTextureRegistry` / `MTexture`. A static ConcurrentHashMap that remembers failures; SBT → embedded OMT → composited Skija Image; state-aware SBO item keys.
- **Users:**
  - heart icons
  - hotbar SBO icons
  - character creation and recipe book `Elm_UI.sbt`
- **Fixtures:** none directly.
- **Decision:** (#301) retained-bridge. Game facade over the engine `MTextureCache`, the single texture owner; documents resolve SBT/OMT/SBO-item images through it (`ResolvedUiAssets`, item-icon provider), so it stays as the asset cache under both paths.

### block-icon-renderer
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.UI.menus.BlockIconRenderer`, built by `UIRenderer.initializeBlockIconRenderer` (`UIRenderer.java:60-65`). No cleanup.
- **Callers:** hotbar, inventory, workbench, furnace, recipe book, dragged item.
- **Draw:**
  - Per icon: save about 12 GL states, then viewport and scissor to the slot (Y-flip uses live `Game.getWindowHeight`), and clear depth.
  - World shader with `u_isUIElement`.
  - Ortho ±0.6; view rotate X 30°, Y −45°, scale 0.8.
  - Texture array on unit 1; SBO hand mesh or a cached cube.
  - Blending only for the three leaf blocks (hard-coded, not `BlockRenderTraits`).
- **Leaves behind:** the unit-1 binding, the depth function, and its matrix uniforms.
- **Performance:** about 500 `glGet` calls per frame with the inventory open.
- **Fixtures:** none.
- **Decision:** (#301) retained-bridge. Documents draw 3D block icons through the `stonebreak:item-icon` provider (`ui.runtime.providers.ItemIconAtlas`), which renders each icon once into an offscreen page with this renderer (`BlockIconPainter.LEGACY`): same shader, view and leaf blending, no depth clear in the world buffer. Hard visual #2 is kept by reuse, not replica.

### item-icon-renderer
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.UI.menus.ItemIconRenderer` (Skija), built in `UIRenderer.initializeSkijaRenderers`.
- **Draw:**
  - SBO items: the shared `MTextureRegistry.getForSboItem` image (state-aware), drawn with alpha (#330). It used to be a
    private `SpriteVoxelizer` raster created as `ColorAlphaType.OPAQUE`, which painted transparent pixels black.
  - Block items: the top face read back from the texture array.
  - Fallback swatches: green or purple.
  - **Each call opens its own Skija frame** (:86-98), so outside an outer frame that is a full flush per icon.
- **Fixtures:** none.
- **Decision:** (#301) retained-bridge, kept outside documents. No document calls it: documents draw item icons
  through `stonebreak:item-icon` (`ItemIconProvider` + `ItemIconAtlas`, the same `MTextureRegistry` sprite rule #330).
  Its remaining callers are the legacy rollback paths (container screens, the legacy hotbar, `OverlayRenderer`); it is
  deleted with them when those migrations are signed off.
  **(#302) retired:** deleted with the legacy screens, along with the `UIRenderer.renderItemIcon/renderQuad/renderOutline`
  delegates. `ItemSlotSpriteAlphaTest` now checks the `MTextureRegistry` image the provider draws.

### entity-preview-renderer
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.models.entities.EntityRenderer#renderEntityPreview` (:186) and `#renderPlayerPreview` (:229, 242).
- **Callers:** `ui.runtime.providers.EntityPreviewProvider` only (#302: the three legacy callers,
  `SkijaCharacterCreationRenderer`, `CharacterRenderCoordinator` and `SkijaGlossaryRenderer`, are deleted).
  (`rendering/models/entities/PlayerFigureRenderer.java:145` is a world use.)
- **Draw:** each caller sets the scissor, viewport and orbit camera itself; the renderer supplies a UI lighting rig. There is no shared slot abstraction.
- **Fixtures:** none.
- **Decision:** (#301) retained-bridge. Documents show 3D models through the `stonebreak:entity-preview` provider (`ui.runtime.providers.EntityPreviewProvider` on `GlPreviewProvider`), which calls `renderPlayerPreview`/`renderEntityPreview` into a provider target. Hard visual #1 is kept by reuse.

### tab-strip-layout
- **Kind:** custom-renderer (shared layout).
- **Owner:** `com.stonebreak.ui.TabStripLayout`: 5 tabs of 84×28 with a 4 px gap, × uiScale, centred on the screen (not the panel).
- **Users:** inventory drawing and hit-testing, character screen.
- **Fixtures:** none.
- **Decision:** (#301) retained-bridge: host layout, the single source of the strip's integer geometry. The character
  sheet's contract publishes the strip from it (`CharacterSheetContracts`), the inventory document's code-behind
  mirrors its rounding (#300), and the legacy screens keep using it; both strips stay pixel-identical across the swap.

### ability-icon-cache
- **Kind:** custom-renderer (asset cache).
- **Owner:** `com.stonebreak.rpg.classes.AbilityIconCache`, a static HashMap of Skija Images that is never closed.
- **Notes:** `computeIfAbsent` with a null result means a missing icon is re-read and logged every frame.
- **Users:** GaugePanel, ClassAbilitiesTabRenderer, ClassesTabRenderer.
- **Fixtures:** none.
- **Decision:** (#301) retained-bridge. Asset cache read by the `GaugePanel` painters, which documents reach through the `stonebreak:class-gauge` provider (#300); also by the character screens until they migrate. The null re-read per frame stays recorded above.

### opengl-quad-renderer
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.rendering.UI.components.OpenGLQuadRenderer` + `UIQuadRenderer` (one VAO, dynamic VBO).
- **Notes:**
  - `drawQuad`, `drawTexturedQuadUI` and `drawFlat2DItemInSlot` are effectively dead.
  - `setWindowDimensions` is never called (window size 0×0).
  - The only live use is passing through the depth curtain.
- **Fixtures:** none.
- **Decision:** (#301) retained-bridge. Not a surface: a GL helper whose live paths are the flat block icons of `BlockIconRenderer` (`drawFlat2DItemInSlot`, reached by the item-icon provider) and the depth curtain. Its dead `drawQuad`/`drawTexturedQuadUI` go with the final dead-code sweep.

### legacy-stb-font
- **Kind:** custom-renderer.
- **Owner:** `com.stonebreak.ui.Font`: an STB-baked 512² alpha texture of Roboto, `rendering/core/ResourceManager.java:24`.
- **Notes:** passed into `InventoryScreen` (GS:105) and gating its construction (GS:104), but `drawText` has no caller. Allocated GPU memory with no visual. Retire it explicitly.
- **Fixtures:** none.
- **Decision:** (#301) retired. `ui.Font` and its `ResourceManager`/`Renderer`/`Game.getFont` plumbing are deleted; `InventoryScreen` no longer takes it and `GameScreens` no longer gates the inventory and recipe screens on it. It had no draw caller, so nothing visible changed; it freed a 512² alpha texture. The Roboto TTF stays in resources (unused).

## Coverage method

Run from `stonebreak-game/src/main/java/com/stonebreak/` unless noted (zsh: quote globs).

1. File inventory: `find ui rendering/UI core -name '*.java' | xargs wc -l`.
2. Registries and state machine: read `core/GameState.java`, GS, GSC, `core/Game.java`.
3. What is actually drawn: read FR end to end for every GameState branch, then `rendering/Renderer.java` (UI construction at :129-178, `renderChat`/`renderOverlay` :505-530), `rendering/UI/UIRenderer.java` and OR.
4. Input: read MIR, IH, UMR, UTK, `input/ChatInputRouter.java`, `input/DebugKeyHandler.java`, `input/MouseCaptureManager.java` and `core/Main.java:106-189`.
5. Skija users outside the UI packages: `grep -rln "beginFrame(\|getCanvas()\|io.github.humbleui" --include='*.java' . | grep -v "^./ui/\|^./rendering/UI/"`. Real hits: `battle/stage/FocusBattle.java`, `rpg/classes/AbilityIconCache.java`. The rest are name collisions.
6. Every UI component's users: `grep -rlw <Class> --include='*.java' .` for each component (ScreenDropletOverlay, MScreenFx, MWorldMarker, MHotbarRenderer, HotbarScreen, …).
7. Scale: `grep -rc getUiScale --include='*.java' . | grep -v ':0$'`.
8. Controllers: `grep -rn "glfwGetGamepad\|glfwJoystick\|GLFW_GAMEPAD\|glfwGetJoystick" --include='*.java' .` (no hits at the pinned commit; since #288 only `ui/runtime/GamepadUiSource.java`, which serves documents).
9. NanoVG remnants: `grep -rln "nanovg\|NanoVG\|nvg" --include='*.java' .` (comments only).
10. 3D previews: `grep -rn "renderPlayerPreview\|renderEntityPreview" --include='*.java' .`.
11. World-pass UI-like drawing: grep `rendering/` for `highlight|outline|crack|selection|billboard|nametag|vignette|flash|fade|tint`.
12. Tests: `find stonebreak-game/src/test/java/com/stonebreak -name '*Test.java' | grep -iE "ui/|masonry|screen|hud|chat|menu|overlay|crosshair|hotbar|debug|focusBattle|battle|inventory|furnace|recipe|glossary|statistic|tooltip|intro|loading|settings|terrainMapper|worldSelect|character"`. Plus fixture search: `find . \( -iname '*golden*' -o -iname '*snapshot*' -o -iname '*fixture*' \)`.
13. Four parallel read-only research passes (shell menus, in-world screens, HUD/overlays, Focus battle). Their claims were spot-checked against source before inclusion:
    - FrameGrab
    - `FocusBattle.step`
    - loading-screen font leak
    - MainMenu level-triggered keys
    - furnace `close()`
    - depth curtain null-player path
    - chat tab hit-test
    - immediate-mode overlays
    - awareness bracket
    - chat wall-clock fade

## Known gaps

| gap | suggested owner |
|---|---|
| No golden images anywhere. The battle raster tests are relative, so a pixel-different migration passes. No resolution × DPI × uiScale fixture set exists for any non-battle screen. **#296: pause and furnace baselined** (`ui/fidelity/`, standard viewports × variants, pinned font/clock/seed); other screens get theirs when their wave starts. DPI stays 1 (no DPI handling exists). | #296 → each wave |
| ~~Online 6-button pause layout has no test seam~~ **Done (#296):** `ui.UiOnlineState.override`. | #297 (+#296) |
| Field pause drawn twice (≈72 % scrim) vs battle pause once (≈47 %); Resume never highlights. Decide preserve vs fix and record it. | #297 |
| Raw-GL 3D previews (character creation, character sheet, glossary) and 3D block icons need a render-provider or viewport-hole contract in the document model. | #286, #289 |
| Battle timing contracts: C1/C2 split, WYSIWYG grading, identity-deduped events, render-locked floater births, three 4 s accumulators, card-to-camera constants. These need explicit Lua and animation semantics before the battle migrates. | #292, #295, #301 |
| Escape is dead in STATISTICS and GLOSSARY (not polled); glossary hover never fires; character-creation keyboard dead (#302: Escape now asks before leaving, Tab disabled); level-triggered keys in the main menu, settings and multiplayer; Esc cascade Host/Join → main menu; Esc-closes-chat-also-pauses (inferred). Existing behaviour must be recorded and preserved or consciously changed. | #288 |
| Double-polled input (workbench and recipe book) and double `update` (inventory, workbench). The new router's event ordering is defined in [ui-input.md](ui-input.md) §2–3 (#288); each screen's legacy quirks are still recorded and preserved or consciously changed when it migrates. | #297–#301 |
| Hit-test/render mismatches: chat tabs (unscaled 70 px vs 80·s); workbench pickup offset by slotPadding; invisible workbench buttons and tabs; inventory side-column drop; scrolled-out buttons in character tabs and settings. | #300, #299, #301 |
| ~~Item sprites opaque in screens, alpha in the hotbar~~ **Decided (#330):** alpha everywhere from the shared `MTextureRegistry` image; the legacy `ItemIconRenderer` now follows it, so gates compare sprite rects normally. | #298, #300 |
| Item-loss bugs (furnace close while dragging, furnace shift-click into full inventory, workbench cursor stack on quit); server accepts furnace snapshots without conservation. File as separate bugs; migration must not "fix" them silently. | #298, #300 (+ new Mortar bugs) |
| Mixed scaling: hearts, gauges, crosshair, stealth HUD, world markers, F3, emoji picker, recipe book, character creation, terrain mapper, loading and multiplayer ignore uiScale; no DPI awareness. Define layout units. | #287 |
| Clock zoo: `nanoTime` epoch (furnace), `currentTimeMillis` (chat fade, GIF, carets, splash, world-select card), `getTotalTimeElapsed` (previews, sparkles), render-path dt (damage numbers, overlays), fixed 1/60 (settings scroll), frame dt. Define a UI time source. **#296:** the presentation wall-clock reads (furnace, chat fade, GIF, carets, splash pulse and pick) go through the pinnable `ui.UiWallClock`; the dt-driven ones (`getTotalTimeElapsed`, render-path dt) and input/safety timing (double-click, search debounce, world-select card delays, UI-scale auto-revert) do not. Documents use #295 `UiClocks`. | #295, #296 |
| Legacy immediate-mode GL effects (underwater, dodge, droplets) need a compatibility profile; droplets used unseeded randomness (**#296: seeded through `UiWallClock`**). | #286, #301 |
| Lifecycle leaks: no shell or per-world screen disposed except four; loading screen leaks 9 Fonts per frame; AbilityIconCache, emoji caches and SoundEmitterRenderer VBO never released. Define instance and dispose rules. | #289, #302 |
| Dead or vestigial code: world-select create dialog, loading error panel, `HotbarRenderer.java`, workbench/furnace hotbar renderers, `InventoryMouseHandler`, OpenGLQuadRenderer API, four depth-curtain methods, `ui.Font`, `WorldSelectConfig`, `HotbarTheme` colours. Decide migrate vs delete per item. | #299, #300, #301 |
| World-pass UI-like markers (Illusionist revealed outline) and the block crack overlay (judged world geometry, out of scope). Confirm the ownership boundary. | #301 |
| Shared `ui.startupIntro.tween` easing package used by MasonryUI and the battle camera must move before the Masonry extraction. | #286 |
| No controller/gamepad support and no keybinding system exist for legacy screens; hard-coded "SPACE" and "W/A/S/D" hints. #288 added controllers, `UiActionMap` bindings and remappable `actionHints` for documents only; a migrated screen gains them, and that is an addition, not a regression baseline. | #297–#301 |
| Representative-state screenshots at each supported resolution/DPI/scale with pinned fonts, time and seed were **not captured** in this pass (ledger only). **#296:** pause and furnace captured as committed baselines; live back-buffer shots via `-Dstonebreak.autopause` + `-Dstonebreak.autoscreenshot` + `-Dstonebreak.ui.pinclock` (world behind is not pinned). | #296 → each wave |
