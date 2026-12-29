-- What Stonebreak paints itself in its UI documents, for the C++ editor (OpenMason, docs/plugins.md, "Painting a game's looks"): the same
-- as ui/theme and the draw providers of ui/runtime/providers paint in a preview, where no game runs. UiLooksRecordingTest records what they
-- paint; when one of them changes, this has to follow.

local floor, max, min, sin, cos, pi = math.floor, math.max, math.min, math.sin, math.cos, math.pi

-- The game reckons in floats. Where a last bit decides over a pixel, so does this.
local function f32(v) return (string.unpack("<f", string.pack("<f", v))) end
local function round(v) return floor(v + 0.5) end
local function clamp01(v) return min(1, max(0, v)) end

-- --- Colours ---------------------------------------------------------------------------------------------

local function with_alpha(color, alpha) return alpha << 24 | (color & 0xFFFFFF) end
local function opacity(color, a) return with_alpha(color, round(255 * clamp01(a))) end
local function fade(color, a) return with_alpha(color, round((color >> 24) * clamp01(a))) end
local function lerp(a, b, t)
  local out = 0
  for shift = 24, 0, -8 do
    local from, to = a >> shift & 255, b >> shift & 255
    out = out | round(from + (to - from) * t) << shift
  end
  return out
end
local function ramp(f, low, mid, high)
  if f <= 0.2 then return low elseif f >= 0.6 then return high end
  local k = (f - 0.2) / 0.4
  return k < 0.5 and lerp(low, mid, k * 2) or lerp(mid, high, (k - 0.5) * 2)
end
-- "#RRGGBB" or "#RRGGBBAA"
local function color_of(text, none)
  local hex = type(text) == "string" and text:match("^#(%x+)$")
  local n = hex and tonumber(hex, 16)
  if n and #hex == 6 then return 0xFF000000 | n end
  if n and #hex == 8 then return n >> 8 | (n & 255) << 24 end
  return none
end

local TEXT, SHADOW, ACCENT, DISABLED = 0xFFF7F7F2, 0xFF1A1A1A, 0xFFFFCC55, 0xFF787878
local BORDER, TRACK, GLOSS, BLUE = 0xFF141414, 0xFF1E1E1E, 0x38FFFFFF, 0xFF6A82C8

-- --- Stone -----------------------------------------------------------------------------------------------

local function stone_of(base, own)
  local out = {}
  for k, v in pairs(base) do out[k] = v end
  for k, v in pairs(own) do out[k] = v end
  return out
end
local panel = { fill = 0xFF6B6B6B, border = 0xFF1F1F1F, highlight = GLOSS, shadow = 0x55000000, drop = 0x66000000, dark = 0x38000000, light = 0x22FFFFFF }
local flat_button = { border = BORDER, highlight = 0x3CFFFFFF, shadow = 0x60000000, dark = 0x38000000, light = 0x1CFFFFFF }
local hud = { fill = 0xE02A2A2E, border = BORDER, highlight = 0x2CFFFFFF, shadow = 0x66000000, drop = 0x70000000, dark = 0x24000000, light = 0x12FFFFFF }
local slot = { fill = 0xFF252525, border = 0xFF151515, highlight = 0x55000000, shadow = 0x1AFFFFFF, dark = 0x38000000, light = 0x22FFFFFF }

local function stone(name, radius, colors)
  mason.surface("stonebreak:" .. name, function(c, x, y, w, h) c.stone(x, y, w, h, radius, colors) end, name)
end
local function surface(name, paint) mason.surface("stonebreak:" .. name, paint, name) end

local function hud_frame(c, x, y, w, h, accent)
  if w <= 0 or h <= 0 then return end
  c.stone(x, y, w, h, min(4, min(w, h) / 2), hud)
  if accent and w > 12 and h > 8 then c.round(x + 4, y + 2.5, w - 8, 2, 1, accent) end
end

-- --- Surfaces --------------------------------------------------------------------------------------------

stone("container", 4, stone_of(panel, { fill = 0xBF6B6B6B }))
stone("panel-deep", 4, stone_of(panel, { fill = 0xFF4E4E4E }))
stone("hotbar", 8, stone_of(panel, { fill = 0xC8282828, border = 0xFF505050, highlight = 0x22FFFFFF, shadow = 0x44000000, drop = 0x78000000 }))
stone("dirt", 4, stone_of(panel, { fill = 0xBF5C4033, border = 0xFF2A1A0A, drop = 0, light = 0x1A7A5A2A }))
stone("filter-bar", 4, stone_of(panel, { fill = 0xBF3C3C3C, drop = 0 }))
stone("tip-strip", 3, { fill = 0xCC1A1A1A, border = 0xFF141414, highlight = 0x1AFFFFFF, shadow = 0x1A000000 })
stone("slot", 3, slot)
for name, fill in pairs { [""] = 0xFF4C4C4C, ["-hover"] = 0xFF626680, ["-active"] = 0xFF7A7A7A, ["-dim"] = 0xFF3C3C3C, ["-disabled"] = 0xFF333333 } do
  stone("tab" .. name, 3, stone_of(flat_button, { fill = fill }))
end
for name, fill in pairs { [""] = 0xFF4C4C4C, ["-hover"] = 0xFF626680, ["-disabled"] = 0xFF333333 } do
  stone("mini-button" .. name, 2, stone_of(flat_button, { fill = fill }))
end
surface("hud", function(c, x, y, w, h) hud_frame(c, x, y, w, h) end)

-- A rounded fill with a line half a pixel inside its edge.
local function well(c, x, y, w, h, radius, fill, line, width)
  c.round(x, y, w, h, radius, fill)
  c.round(x + 0.5, y + 0.5, w - 1, h - 1, radius, { color = line, stroke = width })
end
surface("search-field", function(c, x, y, w, h) well(c, x, y, w, h, 3, 0xFF1F1F1F, 0xFF0F0F0F, 1) end)
surface("search-field-active", function(c, x, y, w, h) well(c, x, y, w, h, 3, 0xFF2A2A2A, BLUE, 1.5) end)
surface("input-well", function(c, x, y, w, h)
  c.round(x, y, w, h, 3, TRACK)
  c.rect(x + 1, y + 1, w - 2, 2, 0x33000000)
  c.round(x + 0.5, y + 0.5, w - 1, h - 1, 3, { color = BLUE, stroke = 1.5 })
end)
-- The chat's tabs: round above, flat where they meet the panel.
local function folder_tab(c, x, y, w, h, fill, line, width)
  well(c, x, y, w, h, { 4, 4, 0, 0 }, fill, line, width)
  c.rect(x + 1, y + 1, w - 2, 1, GLOSS)
end
surface("folder-tab", function(c, x, y, w, h) folder_tab(c, x, y, w, h, 0xFF4C4C4C, 0xFF1F1F1F, 1) end)
surface("folder-tab-active", function(c, x, y, w, h) folder_tab(c, x, y, w, h, 0xFF6B6B6B, ACCENT, 1.5) end)

-- --- Symbols ---------------------------------------------------------------------------------------------

local function symbol(name, paint)
  mason.symbol("stonebreak:" .. name, function(c, x, y, w, h, color)
    if w > 0 and h > 0 and color >> 24 ~= 0 then paint(c, x, y, w, h, color) end
  end, name)
end

symbol("crafting-arrow", function(c, x, y, w, h, color)
  local cy, shaft, thick, half = y + h / 2, w * 0.55, min(h, max(2, h * 0.28)), h * 0.42
  local face = x + shaft
  c.rect(x, cy - thick / 2, shaft, thick, color)
  c.path({ "M", face, cy - half, x + w, cy, face, cy + half, "Z" }, color)
end)

symbol("heart", function(c, x, y, w, h, color)
  local cx, cy, s = x + w / 2, y + h / 2, min(w, h)
  c.circle(cx - 0.15 * s, cy - 0.11 * s, 0.17 * s, color)
  c.circle(cx + 0.15 * s, cy - 0.11 * s, 0.17 * s, color)
  c.path({ "M", cx - 0.3 * s, cy - 0.05 * s, cx + 0.3 * s, cy - 0.05 * s, cx, cy + 0.34 * s, cx - 0.3 * s, cy - 0.05 * s }, color)
end)

symbol("smiley", function(c, x, y, w, h, color)
  local cx, cy, r = x + w / 2, y + h / 2, min(w, h) / 2 - 4
  local line = { color = color, stroke = 1.5 }
  c.circle(cx, cy, r, line)
  c.circle(cx - r * 0.28, cy - r * 0.22, 1.3, color)
  c.circle(cx + r * 0.28, cy - r * 0.22, 1.3, color)
  local sw, sh = r * 0.75, r * 0.4
  c.arc(cx - sw / 2, cy + r * 0.1, sw, sh, 0, 180, line)
end)

local function nav_arrow(left)
  return function(c, x, y, w, h, color)
    local cy, pad, head = f32(y + h / 2), f32(w * f32(0.18)), f32(h * f32(0.3))
    local tip, tail = f32(x + pad), f32(f32(x + w) - pad)
    if not left then tip, tail = tail, tip end
    local back = left and f32(tip + head) or f32(tip - head)
    c.path({ "M", tail, cy, tip, cy, "M", back, cy - head, tip, cy, back, cy + head },
      { color = color, stroke = max(2, h * 0.13), cap = "round", join = "round" })
  end
end
symbol("nav-left", nav_arrow(true))
symbol("nav-right", nav_arrow(false))

-- --- The slot --------------------------------------------------------------------------------------------

mason.widget("stonebreak:ItemSlot", function(c, x, y, w, h, scale, e)
  if not e.class("skinned") then c.stone(x, y, w, h, 3, slot) end
  if e.state("hover") then c.round(x + 1, y + 1, w - 2, h - 2, 3, 0x33FFFFFF) end
  local stack = e.prop("stack")
  if type(stack) == "table" and stack.selected == true then c.rect(x + 1, y + 1, w - 2, h - 2, { color = 0xCCFFCC55, stroke = 2 }) end
  e.provider()
end, "ItemSlot")

-- --- Draw providers --------------------------------------------------------------------------------------

local function provider(name, paint)
  mason.provider("stonebreak:" .. name, function(c, x, y, w, h, scale, e)
    local params = e.prop("params")
    paint(c, x, y, w, h, scale, type(params) == "table" and params or nil, e)
  end)
end
local function number(params, name, none)
  local v = params and params[name]
  return type(v) == "number" and f32(v) or none
end

-- Without a game there is no film, no map and nobody whose gauge it could be.
provider("intro-video", function(c, x, y, w, h) c.rect(x, y, w, h, 0xFF000000) end)
provider("terrain-map", function(c, x, y, w, h)
  c.rect(x, y, w, h, 0xFF0E0E0E)
  c.rect(x, y, w, h, { color = 0xFF1F1F1F, stroke = 2 })
end)
provider("class-gauge", function() end)

provider("dirt-backdrop", function(c, x, y, w, h, scale, p)
  local tile = number(p, "tileScale", 4)
  if tile <= 0 then tile = 4 end
  c.rect(x, y, w, h, 0xFF2C2C2C)
  c.save()
  c.scale(tile, tile)
  c.rect(x / tile, y / tile, w / tile, h / tile, { image = "ui/mainMenu/Dirt.png" })
  c.restore()
end)

provider("wood-panel", function(c, x, y, w, h)
  local wood = "ui/recipeScreen/Elm_UI.sbt"
  if not c.image_size(wood) then return end
  c.clip_round(x, y, w, h, 4, true)
  c.save()
  c.translate(x, y)
  c.scale(4, 4)
  c.rect(0, 0, w / 4, h / 4, { image = wood })
  c.restore()
  c.rect(x, y, w, h, 0xAA000000)
end)

provider("ability-icon", function(c, x, y, w, h, scale, p)
  local path = p and p.path
  if type(path) == "string" and path ~= "" then c.image(path, x, y, w, h) end
end)

local emoji = { banana = "PNGS/Banana.png", sword = "PNGS/Sword.png", swords_crossed = "PNGS/Swords_Crossed.png", rage = "PNGS/Rage.png",
  rampage = "PNGS/Rampage.png", skull_crusher = "PNGS/Skull_Crusher.png", problem = "GIFS/Problem.gif" }
provider("chat-emoji", function(c, x, y, w, h, scale, p)
  local file = p and emoji[p.emoji]
  if not file then return end
  file = "ui/textChat/emoji" .. file
  local frames, total = c.frames(file), 0
  if #frames < 2 then return c.image(file, x, y, h, h) end
  for i, millis in ipairs(frames) do
    if millis <= 0 then frames[i] = 100 end
    total = total + frames[i]
  end
  local at, frame = mason.millis() % total, 1
  while at >= frames[frame] do
    at = at - frames[frame]
    frame = frame + 1
  end
  -- The game puts each frame over those before it, whatever the file says about them.
  c.image(file, x, y, h, h, { frame = frame - 1, kept = true })
end)

local function vital_heart(c, x, y, s, color)
  local r = s * 0.27
  local ly = y + r
  c.circle(x + r, ly, r, color)
  c.circle(x + s - r, ly, r, color)
  c.path({ "M", x, ly, x + s / 2, y + s, x + s, ly, "Z" }, color)
end
local function diamond(c, x, y, s, color)
  c.path({ "M", x + s / 2, y, x + s, y + s / 2, x + s / 2, y + s, x, y + s / 2, "Z" }, color)
end
provider("pips", function(c, x, y, w, h, scale, p)
  if not p then return end
  local pip = p.shape == "diamond" and diamond or vital_heart
  local size, filled = number(p, "size", 13) * scale, number(p, "filled", 0)
  local step = size + number(p, "gap", 2) * scale
  local lit, dim = color_of(p.color, 0xFFCC2222), color_of(p.dim, 0xFF551111)
  for i = 0, number(p, "count", 0) // 1 - 1 do pip(c, x + i * step, y, size, i < filled and lit or dim) end
end)

provider("setup-icon", function(c, x, y, w, h, scale, p)
  local status, r = p and p.status, h / 2
  local cx, cy = x + w / 2, y + r
  local function line(color, width, ...) c.path({ "M", ... }, { color = color, stroke = width * scale, cap = "round" }) end
  local ink, faint = 0xFF0D1015, 0xFF5A6470
  if status == "done" then
    c.circle(cx, cy, r, 0xFF4CC36A)
    line(ink, 2.6, cx - r * 0.45, cy + r * 0.02, cx - r * 0.1, cy + r * 0.38, cx + r * 0.48, cy - r * 0.35)
  elseif status == "failed" then
    c.circle(cx, cy, r, 0xFFE05252)
    local d = r * 0.38
    line(ink, 2.6, cx - d, cy - d, cx + d, cy + d)
    line(ink, 2.6, cx + d, cy - d, cx - d, cy + d)
  elseif status == "running" then
    c.circle(cx, cy, r, { color = 0xFF26303C, stroke = 3 * scale })
    c.arc(cx - r, cy - r, 2 * r, 2 * r, number(p, "angle", 0), 100, { color = 0xFF5B9BF0, stroke = 3 * scale, cap = "round" })
  else
    c.circle(cx, cy, r, { color = faint, stroke = 1.5 * scale })
    if status == "skipped" then line(faint, 2, cx - r * 0.4, cy, cx + r * 0.4, cy) end
  end
end)

provider("screen-vignette", function(c, x, y, w, h, scale, p, e)
  if not p then return end
  local intensity = number(p, "intensity", number(p, "vignette", 0))
  local peak = min(1, intensity) * 0.45
  if not (intensity > 0.002 and w > 0 and h > 0 and peak > 0.002) then return end
  local own, corner = e.custom("--vignette-inner"), f32(math.sqrt(2))
  local color = color_of(e.custom("--vignette-color") or p.color, 0xFFB0101A)
  local inner = max(0, min(corner - 0.06 - 0.05, type(own) == "number" and f32(own) or number(p, "inner", 0.45)))
  local outer = max(inner + 0.05, corner - 0.06)
  local colors, stops = {}, {}
  for i = 0, 12 do
    local r = inner + (corner - inner) * i / 12
    local k = clamp01((r - inner) / (outer - inner))
    stops[i + 1] = r / corner
    colors[i + 1] = opacity(color, peak * k * k * (3 - 2 * k))
  end
  c.translate(x + w / 2, y + h / 2)
  c.scale(w / 2, h / 2)
  c.rect(-1, -1, 2, 2, { radial = { x = 0, y = 0, r = corner, colors = colors, stops = stops } })
end)

-- --- The furnace -----------------------------------------------------------------------------------------

local function crucible(x, y, w, h, scale, p)
  local size, gap = round(number(p, "slotSize", 40) * scale), round(number(p, "slotGap", 8) * scale)
  local chute = 12 * scale
  local s = { cx = x + w / 2, cy = y + h / 2, size = size, out = size + gap }
  s.r = max(chute, s.out - size / 2 - chute)
  return s
end

-- From dark red over orange to nearly white.
local function heat(v)
  v = min(1, max(v, 0.15))
  local from, to, t = { 0x50, 0x10, 0x05 }, { 0xE8, 0x7D, 0x1C }, v / 0.5
  if v >= 0.5 then from, to, t = to, { 0xFF, 0xE8, 0xB0 }, (v - 0.5) / 0.5 end
  local out = 0xFF
  for i = 1, 3 do out = out << 8 | floor(from[i] + t * (to[i] - from[i])) end
  return out
end

local function flame(c, x, base, h, tip_x, color)
  local left, right, ctl_y, tip_y = x - 2.2, x + 2.2, base - h * 0.5, base - h
  local path = { "M", left, base }
  local function curve(x0, y0, x1, x2, y2)
    for k = 1, 8 do
      local u = k / 8
      local v = 1 - u
      path[#path + 1] = v * v * x0 + 2 * v * u * x1 + u * u * x2
      path[#path + 1] = v * v * y0 + 2 * v * u * ctl_y + u * u * y2
    end
  end
  curve(left, base, x - 2.2 * 1.4, tip_x, tip_y)
  curve(tip_x, tip_y, x + 2.2 * 1.4, right, base)
  path[#path + 1] = left
  path[#path + 1] = base
  c.path(path, color)
  c.circle(tip_x, tip_y + 0.5, 1.2, 0xC8FFE2A8)
end

local function lava(c, cx, cy, r, top, fuel, t)
  -- A strip with a wavy top, down to `bottom` and beginning at `start`.
  local function waves(amp, start, bottom, second, color)
    local path = { "M", cx - r, start }
    local x = f32(-r)
    while x <= r do
      path[#path + 1] = cx + x
      path[#path + 1] = top + sin(x * 0.45 + t * 3.2) * amp + (second and sin(x * 0.45 * 2.3 - t * 1.7) * amp * 0.5 or 0)
      x = f32(x + 1.5)
    end
    for _, v in ipairs { cx + r, bottom, cx - r, bottom } do path[#path + 1] = v end
    c.path(path, color)
  end
  waves(min(3, r * 0.1), cy + r + 2, cy + r + 2, true, heat(max(0, fuel - 0.3)))
  local band = top + min(6, r * 0.3)
  waves(min(2.5, r * 0.08), band, band, false, with_alpha(heat(min(1, fuel + 0.2)), 170))

  for i = 0, 2 do  -- bubbles
    local phase = i * 1.7
    local cycle = (t * 0.9 + phase) % 1.6
    if cycle <= 1.2 then
      local rest = 1 - cycle / 1.2
      c.circle(cx + sin(phase * 3.1 + t * 0.7) * r * 0.55, top + (cy + r - top) * rest * 0.8 + 2, 1.5 + 1.5 * rest,
        with_alpha(0xFFFFE2A8, floor(220 * rest)))
    end
  end

  local core, tall = heat(min(1, fuel + 0.35)), min(r * 0.65, 14)
  for i = 0, 4 do
    local xi = -r * 0.75 + (i + 0.5) * (1.5 * r / 5)
    local wobble = sin(t * 6 + i * 1.3) * 0.5 + sin(t * 11 + i * 2.7) * 0.25
    local h = tall * (0.55 + 0.35 * sin(t * 5.5 + i * 1.9)) * (0.7 + 0.3 * max(0.1, fuel))
    flame(c, cx + xi, top + sin(xi * 0.45 + t * 3.2) * 1.5, h, cx + xi + wobble * 2, core)
  end
end

provider("furnace-crucible", function(c, x, y, w, h, scale, p)
  local s, fuel, t = crucible(x, y, w, h, scale, p), number(p, "fuel", 0), f32(mason.time())
  local lit = fuel > 0 or p and p.cooking == true
  local cx, cy, r, half = s.cx, s.cy, s.r, s.size / 2

  -- Chutes to the slots: what is to be melted above, the fuel below, what comes out on the right.
  local above = round(cy - s.out - half) + s.size
  c.round(cx - 3, above, 6, cy - above, 2, 0xA04A4A4A)
  c.round(cx - 3, cy, 6, round(cy + s.out - half) - cy, 2, 0xA04A4A4A)
  c.round(cx, cy - 3, round(cx + s.out - half) - cx, 6, 2, 0xA04A4A4A)

  if lit then
    local pulse = 0.85 + 0.15 * sin(t * 4)
    c.circle(cx, cy, r + 9, with_alpha(heat(fuel), floor(60 * pulse)))
    c.circle(cx, cy, r + 5, with_alpha(heat(fuel), floor(110 * pulse)))
  end
  c.circle(cx, cy, r + 3, 0xFF1A1A1A)
  c.circle(cx, cy, r + 2, { color = 0xFF3A3A3A, stroke = 1.5 })
  c.circle(cx, cy, r, 0xFF0A0405)
  if lit then
    local bowl = { "M", cx + r - 1, cy }
    for i = 1, 36 do
      local a = 2 * pi * i / 36
      bowl[#bowl + 1] = cx + (r - 1) * cos(a)
      bowl[#bowl + 1] = cy + (r - 1) * sin(a)
    end
    c.save()
    c.clip_path(bowl, true)
    lava(c, cx, cy, r, cy + r - 2 * r * max(fuel, 0.05), fuel, t)
    c.restore()
  end
  c.circle(cx - r * 0.3, cy - r * 0.3, r * 0.3, 0x28FFFFFF)
end)

provider("furnace-progress", function(c, x, y, w, h, scale, p)
  local s = crucible(x, y, w, h, scale, p)
  local function ring(r, share, color, width)
    if share > 0 then c.arc(s.cx - r, s.cy - r, 2 * r, 2 * r, -90, 360 * min(share, 1), { color = color, stroke = width }) end
  end
  c.circle(s.cx, s.cy, s.r + 8, { color = 0x40000000, stroke = 3 })
  ring(s.r + 8, number(p, "progress", 0), 0xFFE87D1C, 3)
  ring(s.r + 4, number(p, "fuel", 0), 0xFFFFC04A, 2)
end)

-- --- The battle HUD --------------------------------------------------------------------------------------
-- The still battle of BattleHudPreview: a monk (142 of 180) and an Ice Archon (610 of 900) at rest, 0.4 seconds in, the command window
-- open. A preview has no typeface for the HUD, so the game writes nothing on it, and neither does this.

local ATB, QI, FOCUS = 0xFF4FC3E0, 0xFF4FCF9A, ACCENT
local HAND_BOB, READY_GLOW = 0.8377313, 0.57515585  -- 0.4 seconds in

-- As large as the window allows; authored for 1280 x 720, and still whole at 1000 x 560.
local function hud_scale(w, h)
  return max(0.1, min(max(1, min(w / 1280, h / 720)), min(w / 1000, h / 560)))
end

-- `glow`: how brightly a full gauge shines.
local function gauge(c, x, y, w, h, fraction, color, s, glow)
  if not (w > 0 and h > 0) then return end
  local o = max(1, s)
  if glow then color = lerp(color, TEXT, 0.5 * glow) end
  c.rect(x, y, w, h, TRACK)
  c.rect(x, y, w * fraction, h, color)
  c.rect(x, y, w * fraction, max(1, h * 0.3), GLOSS)
  if w > o and h > o then c.rect(x + o / 2, y + o / 2, w - o, h - o, { color = BORDER, stroke = o }) end
  if glow then
    c.round(x - o + o / 2, y - o + o / 2, w + 2 * o - o, h + 2 * o - o, s, { color = fade(TEXT, glow), stroke = o })
  end
end

local function command_window(c, x, y, w, h, s)
  hud_frame(c, x, y, w, h, 0xFF7CC4FF)
  if not (w > 0 and h > 0) then return end
  local rows, pad = 6, min(round(10 * s), floor(h / 2))
  local gap = min(round(2 * s), floor(max(0, h - 2 * pad) / (rows - 1)))
  local row = floor(min(30 * s, max(0, (h - 2 * pad - (rows - 1) * gap) / rows)))
  local inset = min(round(10 * s * 0.5), floor(w / 2))
  local rx, rw = x + inset, max(0, w - 2 * inset)
  if row <= 0 or rw <= 0 then return end
  c.clip(x, y, w, h)

  -- The first row is chosen.
  local ry, radius, bar = y + pad, min(3 * s, row / 2), min(3 * s, rw)
  c.round(rx, ry, rw, row, radius, 0xFF3C5090)
  c.round(rx, ry, bar, row, min(bar / 2, radius), ACCENT)
  local gutter, tip = min(row * 1.35, 40 * s), 6 * s
  local size = min(row * 0.72, gutter - tip - 3 * s)
  if size > 2 then
    local hx = rx + gutter - tip - size + min(HAND_BOB * 3 * s, max(0, tip - 1))
    local hy = ry + (row - size) / 2
    for _, pass in ipairs { { 1, SHADOW }, { 0, TEXT } } do
      local mx, my, color = hx + pass[1] + size / 2, hy + pass[1] + size / 2, pass[2]
      c.rect(mx - 0.40 * size, my - 0.16 * size, 0.14 * size, 0.40 * size, color)
      c.rect(mx - 0.24 * size, my - 0.22 * size, 0.34 * size, 0.50 * size, color)
      c.rect(mx + 0.06 * size, my - 0.22 * size, 0.36 * size, 0.17 * size, color)
    end
  end

  -- The third opens the Qi Arts.
  size = row * 0.7
  local mx = rx + rw - 8 * s - size / 2
  local my = y + pad + 2 * (row + gap) + row / 2
  for _, pass in ipairs { { 1, SHADOW }, { 0, QI } } do
    local px, py = mx + pass[1], my + pass[1]
    c.path({ "M", px - 0.14 * size, py - 0.28 * size, px + 0.14 * size, py, px - 0.14 * size, py + 0.28 * size },
      { color = pass[2], stroke = max(1.5, size * 0.11), cap = "round", join = "round" })
  end
end

local function party_window(c, x, y, w, h, s)
  if not (w > 0 and h > 0) then return end
  hud_frame(c, x, y, w, h, 0xFF7CC4FF)
  local pad, gap = 10 * s, 4 * s
  local row, rx, rw = max(0, (h - 2 * pad - 4 * gap) / 5), x + pad, max(0, w - 2 * pad)
  local left = rx + min(58, rw / s * 0.2) * s
  local bar = rx + rw - min(94, rw / s * 0.28) * s - left
  local function line(index, height, fraction, color, glow)
    local tall = min(row, height * s)
    gauge(c, left, y + pad + index * (row + gap) + (row - tall) / 2, bar, tall, fraction, color, s, glow)
  end
  line(1, 14, 142 / 180, 0xFF5EC46A)
  line(3, 10, 1, ATB, READY_GLOW)
  line(4, 14, 0.6, FOCUS)

  -- Three of five Qi.
  local side = min(18 * s, row, (max(0, bar) - 4 * 4 * s) / 5)
  if side <= 0 then return end
  local o, cy = max(1, s), y + pad + 2 * (row + gap) + row / 2
  local function pip(cx, at_y, r, color) c.path({ "M", cx, at_y - r, cx + r, at_y, cx, at_y + r, cx - r, at_y, "Z" }, color) end
  for i = 0, 4 do
    local cx, r = left + i * (side + 4 * s) + side / 2, side / 2
    pip(cx, cy, r, BORDER)
    pip(cx, cy, max(0.5, r - o * 1.5), i < 3 and QI or TRACK)
    if i < 3 and r > 3 * s then pip(cx, cy - r * 0.22, r * 0.3, opacity(TEXT, 0.4)) end
  end
end

local function enemy_plate(c, x, y, w, h, s)
  if not (w > 0 and h > 0) then return end
  hud_frame(c, x, y, w, h, 0xFFE0625E)
  local unit = s * min(1, h / (98 * s))
  local rx, rw = x + 10 * s, max(0, w - 20 * s)
  gauge(c, rx, y + 34 * unit, rw, 14 * unit, 610 / 900, ramp(610 / 900, 0xFFE5484D, 0xFFF2B33D, 0xFF5EC46A), s)
  -- Below the room for the name of an attack.
  local tall, margin = 38 * unit, 2 * s + max(1, s)
  local above = min(18 * s, tall * 0.55) + margin
  local room = tall - above - margin
  local bar = min(room, 10 * s)
  gauge(c, rx, y + 50 * unit + above + (room - bar) / 2, rw, bar, 0.4, ATB, s)
end

local function mode_chip(c, x, y, w, h, s)
  if w <= 0 or h <= 0 then return end
  c.round(x, y, w, h, h / 2, 0xFF2E2E2E)
  c.round(x + 0.5, y + 0.5, w - 1, h - 1, h / 2, { color = BORDER, stroke = 1 })
  local d = min(h * 0.32, 8 * s)
  c.circle(x + (w - (d + 4 * s)) / 2 + d / 2, y + h / 2, d / 2, ATB)
end

-- The layers around the windows (underlays, overlays, topmost) are empty at rest.
local pieces = { command = command_window, party = party_window, enemy = enemy_plate, mode = mode_chip }
provider("battle-hud", function(c, x, y, w, h, scale, p)
  local paint = p and pieces[p.piece]
  if paint then paint(c, x, y, w, h, hud_scale(number(p, "w", 0) // 1, number(p, "h", 0) // 1)) end
end)
