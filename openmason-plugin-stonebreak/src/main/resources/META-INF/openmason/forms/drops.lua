-- "Drops": what a block gives when it is broken, by hand and with certain tools. A table that is there counts even when it is empty (nothing
-- drops); without one the game drops the block itself.
local sb = stonebreak

local DROP, OVERRIDE, TABLE = { "objectId", "min", "max", "chance" }, { "tool", "drops" }, { "default", "byTool" }

local function read_drops(list)
  local out = {}
  for _, v in ipairs(sb.table(list) or {}) do
    local d = sb.table(v) or {}
    local id, least = sb.text(d.objectId, ""), sb.integer(d.min, 1)
    local most, chance = sb.integer(d.max, least), sb.f32(sb.double(d.chance, 1.0))
    if not sb.blank(id) and least >= 0 and most >= least and chance >= 0 and chance <= 1 then
      out[#out + 1] = { objectId = id, min = least, max = most, chancePct = sb.float(chance * 100), kept = sb.kept(d, DROP) }
    end
  end
  return mason.list(out)
end

local function read_overrides(list)
  local out, seen = {}, {}
  for _, v in ipairs(sb.table(list) or {}) do
    local o = sb.table(v) or {}
    local tool = sb.text(o.tool, "")
    if not sb.blank(tool) then
      if seen[tool] then return nil end  -- the game takes none of it then
      seen[tool] = true
      out[#out + 1] = { toolObjectId = tool, drops = read_drops(o.drops), kept = sb.kept(o, OVERRIDE) }
    end
  end
  return mason.list(out)
end

local function write_drops(rows)
  local out = {}
  for _, d in ipairs(rows) do
    if not sb.blank(d.objectId) then
      local least = math.max(0, d.min)
      out[#out + 1] = sb.record(DROP, {
        objectId = d.objectId,
        min = least,
        max = math.max(least, d.max),
        chance = sb.float(sb.f32(math.max(0, math.min(100, d.chancePct))) / 100),
      }, sb.copy(d.kept))
    end
  end
  return mason.list(out)
end

-- The tab ---------------------------------------------------------------------------------------------------------------------------------

local CARD_H, REMOVE_W, INDENT = 52, 26, 18
local TILE_PAD = (CARD_H - sb.TILE) / 2

local function count_label(d) return d.min == d.max and "×" .. d.min or "×" .. d.min .. "–" .. d.max end

local function chance_label(d)
  local p = d.chancePct
  return (p == math.floor(p) and tostring(math.tointeger(p)) or sb.fixed(p, 1)) .. "%"
end

local function tile_label(id)
  local name = sb.local_name(id)
  return #name > 6 and name:sub(1, 5) .. "…" or name
end

local function paint_tile(id, accent)
  return function(g, x, y, w, h, s)
    local base = accent and g.alpha(g.theme.accent, 0.18) or g.shade(g.theme.surface, 0.05)
    g.round(x, y, w, h, 7, g.mix(base, g.theme.hover, s.hover * 0.6))
    g.outline(x, y, w, h, 7, 1, g.mix(accent and g.alpha(g.theme.accent, 0.6) or g.theme.border, g.theme.strong, s.hover))
    if not id then
      g.text("+", x + w / 2, y + h / 2, "center", "regular", 18, g.mix(g.theme.faint, g.theme.text, s.hover))
    elseif not g.picture(id, x + 5, y + 5, w - 10, h - 10) then
      g.fit(tile_label(id), x + 4, y + h / 2, w - 8, "regular", g.caption, g.theme.text)
    end
  end
end

local function paint_remove(g, x, y, w, h, s)
  if s.hover > 0.02 then g.round(x, y, w, h, 6, g.alpha(g.theme.danger, 0.30 * s.hover)) end
  g.text("×", x + w / 2, y + h / 2, "center", "medium", 13, g.mix(g.theme.dim, g.theme.error, s.hover))
end

-- What both kinds of card have: the ground, a tile, a title, a way out. paint_title gets the painter and the title's place.
local function card(ui, id, accent, title_end, paint_title, more)
  local width = math.max(1, ui.available())
  local out = width - REMOVE_W - 6
  local text = TILE_PAD + sb.TILE + 12
  local parts = {
    { id = "bg", x = 0, y = 0, w = width, h = CARD_H, paint = function(g, x, y, w, h)
      g.round(x, y, w, h, 8, accent and g.alpha(g.theme.accent, 0.08) or g.alpha(g.theme.surface, 0.65))
      g.outline(x, y, w, h, 8, 1, accent and g.alpha(g.theme.accent, 0.45) or g.theme.border)
    end },
    { id = "tile", x = TILE_PAD, y = TILE_PAD, w = sb.TILE, h = sb.TILE, paint = paint_tile(id, accent) },
    { id = "deco.title", x = text, y = 0, w = math.max(20, out - 10 - title_end - text), h = CARD_H, paint = paint_title },
  }
  if more then parts[#parts + 1] = more(out - 10) end
  parts[#parts + 1] = { id = "remove", x = out, y = (CARD_H - 24) / 2, w = REMOVE_W, h = 24, paint = paint_remove }
  return ui.strip("##card", width, CARD_H, parts)
end

local PILL_W = 150

-- True: it is to go.
local function drop_card(ui, d, pick)
  local id = not sb.blank(d.objectId) and d.objectId or nil
  local summary = count_label(d) .. "   ·   " .. chance_label(d)
  local use = card(ui, id, false, PILL_W + 10, function(g, x, y, w, h)
    if id then
      g.fit(sb.display_name(id), x, y + h / 2 - 8, w, "medium", g.control, g.theme.text)
      g.fit(id, x, y + h / 2 + 8, w, "regular", g.caption, g.theme.faint)
    else
      g.text("Pick a block or item", x, y + h / 2, "left", "medium", g.control, g.theme.faint)
    end
  end, function(right)
    return { id = "deco.pill", x = right - PILL_W, y = (CARD_H - 24) / 2, w = PILL_W, h = 24, paint = function(g, x, y, w, h)
      g.round(x, y, w, h, h / 2, g.shade(g.theme.surface, 0.06))
      g.outline(x, y, w, h, h / 2, 1, g.theme.border)
      g.text(summary, x + w / 2, y + h / 2, "center", "medium", g.label, g.theme.dim)
    end }
  end)
  if use.hovered == "tile" then ui.help(id and id .. "\nClick to change - right-click to clear" or "Click to pick the dropped block or item") end
  if use.hovered == "remove" then ui.help("Remove this drop") end
  if use.right == "tile" and id then
    d.objectId = ""
    ui.edit()
  end
  if use.clicked == "tile" then pick() end
  return use.clicked == "remove"
end

local function drop_details(ui, d)
  ui.gap(2)
  ui.dim("  ")
  ui.same_line()
  ui.width(110)
  local least = ui.slide_int("Min##min", d.min, 0, 64)
  if least then
    d.min, d.max = least, math.max(least, d.max)
    ui.edit()
  end
  if ui.hovered() then ui.help("Minimum count (Ctrl+click to type)") end
  ui.same_line()
  ui.width(110)
  local most = ui.slide_int("Max##max", d.max, 0, 64)
  if most then
    d.min, d.max = math.min(most, d.min), most
    ui.edit()
  end
  if ui.hovered() then ui.help("Maximum count, inclusive, rolled uniformly (Ctrl+click to type)") end
  ui.same_line()
  ui.dim("   ")
  ui.same_line()
  ui.width(150)
  local chance = ui.slide("Chance##chance", d.chancePct, 0, 100, "%.0f%%")
  if chance then
    d.chancePct = chance
    ui.edit()
  end
  if ui.hovered() then ui.help("Probability this line drops at all (100% = always; Ctrl+click to type)") end
end

-- override: the number of the tool they belong to, or nil.
local function drop_cards(ui, rows, session, override)
  local gone
  for i, d in ipairs(rows) do
    ui.scope((override and "ovr" .. override or "def") .. "_" .. i, function()
      local function pick()
        session.picking = { override = override, drop = i }
        ui.pick("drops", "Pick Ingredient")
      end
      if drop_card(ui, d, pick) then gone = i end
      drop_details(ui, d)
      ui.gap(6)
    end)
  end
  if gone then
    table.remove(rows, gone)
    ui.edit()
  end
end

local function add_drop(ui, rows, label)
  if ui.button(label) then
    rows[#rows + 1] = { objectId = "", min = 1, max = 1, chancePct = 100.0 }
    ui.edit()
  end
end

-- True: it is to go.
local function tool_card(ui, o, pick)
  local tool = not sb.blank(o.toolObjectId) and o.toolObjectId or nil
  local count = #o.drops
  local detail = (tool or "this override does nothing until a tool is chosen")
      .. (count == 0 and "   ·   drops nothing" or "   ·   " .. count .. (count == 1 and " drop" or " drops") .. " replace the defaults")
  local use = card(ui, tool, true, 0, function(g, x, y, w, h)
    local name = x + g.badge(x, y + h / 2 - 8, "TOOL") + 8
    g.fit(tool and "When broken with " .. sb.display_name(tool) or "Pick a tool", name, y + h / 2 - 8, x + w - name, "medium", g.control,
          tool and g.theme.text or g.theme.faint)
    g.fit(detail, x, y + h / 2 + 8, w, "regular", g.caption, g.theme.faint)
  end)
  if use.hovered == "tile" then ui.help(tool and tool .. "\nClick to change the tool" or "Click to pick the tool this override applies to") end
  if use.hovered == "remove" then ui.help("Remove this override and its drops") end
  if use.clicked == "tile" then pick() end
  if use.clicked == "remove" then return true end
  ui.gap(6)
  return false
end

local function title(ui, name, count, hint)
  ui.text(name)
  if count > 0 then
    ui.same_line()
    ui.dim("(" .. count .. ")")
  end
  ui.dim(hint)
  ui.gap(6)
end

local function take_picked(ui, form, session)
  local ref, at = ui.picked("drops"), session.picking
  if not ref or not at then return end
  local override = form.overrides[at.override or 0]
  if at.override and not at.drop then
    if not override then return end
    override.toolObjectId = ref
  else
    local d = (at.override and override and override.drops or form.defaults)[at.drop]
    if not d then return end
    d.objectId = ref
  end
  if ref ~= "" then mason.objects.used(ref) end
  ui.edit()
end

mason.form("drops", {
  load = function(all, asset)
    local drops = sb.table(all.drops)
    local overrides = drops and read_overrides(drops.byTool)
    if not overrides then return { enabled = false, defaults = mason.list {}, overrides = mason.list {} } end
    return { enabled = true, defaults = read_drops(drops.default), overrides = overrides }
  end,

  draw = function(ui, form, asset)
    local session = sb.session("drops", asset)
    take_picked(ui, form, session)
    local on = ui.checkbox("Custom drop table", form.enabled)
    if on ~= nil then
      form.enabled = on
      ui.edit()
    end
    if ui.hovered() then
      ui.help("Off: the game's built-in rule applies (the block drops itself).\nOn: exactly what is listed here drops - an empty list drops nothing.")
    end
    if not form.enabled then return end
    ui.gap(6)
    ui.separator()
    ui.gap(6)

    title(ui, "Default drops", #form.defaults, "When broken by hand, or by a tool that has no override below.")
    if #form.defaults == 0 then
      ui.dim("  Drops nothing.")
      ui.gap(4)
    end
    drop_cards(ui, form.defaults, session)
    add_drop(ui, form.defaults, "+ Add drop##def")
    ui.gap(10)
    ui.separator()
    ui.gap(6)

    title(ui, "Tool overrides", #form.overrides, "Breaking with a listed tool drops that list instead of the defaults.")
    local gone
    for i, o in ipairs(form.overrides) do
      ui.scope("ovr_" .. i, function()
        local function pick()
          session.picking = { override = i }
          ui.pick("drops", "Pick Ingredient")
        end
        if tool_card(ui, o, pick) then gone = i end
        ui.indent(INDENT)
        if #o.drops == 0 then
          ui.dim("Drops nothing with this tool.")
          ui.gap(4)
        end
        drop_cards(ui, o.drops, session, i)
        add_drop(ui, o.drops, "+ Add drop##ovr")
        ui.unindent(INDENT)
        ui.gap(10)
      end)
    end
    if gone then
      table.remove(form.overrides, gone)
      ui.edit()
    end
    if ui.button("+ Add tool override") then
      form.overrides[#form.overrides + 1] = { toolObjectId = "", drops = mason.list {} }
      ui.edit()
    end
  end,

  check = function(form, asset)
    if not form.enabled then return nil end
    local seen = {}
    for i, o in ipairs(form.overrides) do
      if sb.blank(o.toolObjectId) then return "Tool override #" .. i .. " has no tool selected." end
      if seen[o.toolObjectId] then return "Tool '" .. o.toolObjectId .. "' has more than one override." end
      seen[o.toolObjectId] = true
    end
  end,

  write = function(form, all, asset)
    if not form.enabled then
      all.drops = nil
      return
    end
    local overrides, seen = {}, {}
    for _, o in ipairs(form.overrides) do
      if not sb.blank(o.toolObjectId) and not seen[o.toolObjectId] then
        seen[o.toolObjectId] = true
        overrides[#overrides + 1] = sb.record(OVERRIDE, { tool = o.toolObjectId, drops = write_drops(o.drops) }, sb.copy(o.kept))
      end
    end
    all.drops = sb.record(TABLE, { default = write_drops(form.defaults), byTool = mason.list(overrides) }, all.drops)
  end,
})
