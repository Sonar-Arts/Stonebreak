-- "Recipes": what an object is made of.
local sb = stonebreak

-- What a recipe is ------------------------------------------------------------------------------------------------------------------------

local RECIPE, INGREDIENT = { "ingredients", "outputCount", "alwaysSucceeds" }, { "item", "count" }

-- Adds `count` of an item, on top of what the recipe asks for already.
local function add(recipe, item, count, kept)
  for _, e in ipairs(recipe.ingredients) do
    if e.item == item then
      e.count = e.count + count
      return
    end
  end
  recipe.ingredients[#recipe.ingredients + 1] = { item = item, count = count, kept = kept }
end

-- Makes one ingredient another item; where the recipe asks for that already the two become one.
local function replace(recipe, index, item)
  local e = recipe.ingredients[index]
  if e.item == item then return end
  for _, other in ipairs(recipe.ingredients) do
    if other ~= e and other.item == item then
      other.count = other.count + e.count
      table.remove(recipe.ingredients, index)
      return
    end
  end
  e.item = item
end

local function same_recipe(a, b)
  if a.outputCount ~= b.outputCount or #a.ingredients ~= #b.ingredients then return false end
  for _, e in ipairs(a.ingredients) do
    local found = false
    for _, other in ipairs(b.ingredients) do found = found or (other.item == e.item and other.count == e.count) end
    if not found then return false end
  end
  return true
end

-- nil: the game does not read it.
local function read_assembly(r)
  if type(r) ~= "table" then return nil end
  local out = {
    ingredients = {},
    outputCount = sb.integer(r.outputCount, 1),
    alwaysSucceeds = sb.boolean(r.alwaysSucceeds, false),
    kept = sb.kept(r, RECIPE),
  }
  for _, i in ipairs(sb.table(r.ingredients) or {}) do
    local e = sb.table(i) or {}
    local item, count = sb.text(e.item, ""), sb.integer(e.count, 1)
    if sb.blank(item) or count < 1 then return nil end
    add(out, sb.trim(item), count, sb.kept(e, INGREDIENT))
  end
  return out
end

-- A pattern of the old grid: only how many of each it takes still matters. Cells that are null are holes in the list.
local function read_shaped(r)
  if type(r) ~= "table" then return nil end
  local out = { ingredients = {}, outputCount = sb.integer(r.outputCount, 1), alwaysSucceeds = false }
  local pattern = sb.table(r.pattern) or {}
  local last = 0
  for i in pairs(pattern) do last = math.max(last, i) end
  for i = 1, last do
    local item = sb.text(pattern[i], "")
    if not sb.blank(item) then add(out, sb.trim(item), 1) end
  end
  return out
end

local function read_recipes(data)
  local out = {}
  local function take(list, read)
    for _, r in ipairs(sb.table(list) or {}) do
      local recipe = read(r)
      local good = recipe and #recipe.ingredients > 0 and recipe.outputCount >= 1
      for _, other in ipairs(out) do good = good and not same_recipe(other, recipe) end
      if good then out[#out + 1] = recipe end
    end
  end
  if type(data) == "table" then
    take(data.assembly, read_assembly)
    take(data.shaped, read_shaped)
  end
  return mason.list(out)
end

-- What was copied last: an object's id, a recipe. For all files, until the editor is closed.
local copied_ingredient, copied_recipe

-- The tab ---------------------------------------------------------------------------------------------------------------------------------

local CELL, CELL_GAP, CELL_RADIUS, PAD, COUNT_H = 56, 8, 8, 4, 20
local ROW_H = CELL + 4 + COUNT_H
local PER_ROW = 5  -- more wrap
local ARROW = 44
local PILL_W, PILL_H, PILL_GAP = 92, 26, 6
local CHIP_W, CHIP_H, CHIP_GAP = 118, 26, 6
local TOOL_H, TOOL_GAP, SEGMENT, VALUE, LABEL_PAD, SAFE_W = 26, 10, 22, 30, 10, 100

local function index_of(part, prefix)
  return part and part:sub(1, #prefix) == prefix and math.tointeger(tonumber(part:sub(#prefix + 1))) or nil
end

local function paint_pill(label)
  return function(g, x, y, w, h, s)
    local fill = g.mix(g.mix(g.theme.surface, g.theme.hover, s.hover), g.theme.accent, s.selected)
    g.round(x, y, w, h, h / 2, g.shade(fill, -0.06 * s.press))
    if s.selected < 0.5 then g.outline(x, y, w, h, h / 2, 1, g.theme.border) end
    local color = g.mix(g.mix(g.theme.dim, g.theme.on_accent, s.selected), g.theme.text, math.max(0, s.hover - s.selected))
    g.text(label, x + w / 2, y + h / 2, "center", "medium", g.label, color)
  end
end

local function paint_add_pill(g, x, y, w, h, s)
  g.round(x, y, w, h, h / 2, g.mix(g.alpha(g.theme.surface, 0.6), g.theme.hover, s.hover))
  g.outline(x, y, w, h, h / 2, 1, g.mix(g.theme.border, g.theme.strong, s.hover))
  g.text("+", x + w / 2, y + h / 2, "center", "medium", 14, g.mix(g.theme.dim, g.theme.text, s.hover))
end

local function paint_action(label, enabled)
  return function(g, x, y, w, h, s)
    local hover, press = enabled and s.hover or 0, enabled and s.press or 0
    x, y, w, h = x + press, y + press, w - press * 2, h - press * 2
    local fill = g.shade(g.mix(g.theme.surface, g.theme.hover, hover), -0.05 * press)
    if not enabled then fill = g.alpha(g.theme.surface, 0.45) end
    g.round(x, y, w, h, h / 2, fill)
    g.outline(x, y, w, h, h / 2, 1, enabled and g.mix(g.theme.border, g.theme.strong, hover * 0.6) or g.alpha(g.theme.border, 0.5))
    g.text(label, x + w / 2, y + h / 2, "center", "medium", g.label, enabled and g.mix(g.theme.dim, g.theme.text, hover) or g.theme.faint)
  end
end

-- The picture of an object, or its short name; a dictionary shows what is in it in turn, with its sign.
local function paint_ingredient(g, ref, x, y, w, h)
  if not g.picture(ref, x + 8, y + 8, w - 16, h - 16) then g.fit(sb.short_label(ref), x + 5, y + h / 2, w - 10, "regular", g.caption, g.theme.text) end
  if sb.is_dictionary(ref) then g.fit("#", x + 4, y + 9, 12, "bold", g.caption, g.theme.accent) end
end

local function paint_cell(ref)
  return function(g, x, y, w, h, s)
    x, y, w, h = x + s.press, y + s.press, w - s.press * 2, h - s.press * 2
    g.round(x, y, w, h, CELL_RADIUS, g.mix(g.shade(g.theme.surface, -0.03), g.theme.hover, s.hover))
    g.outline(x, y, w, h, CELL_RADIUS, 1, ref and g.mix(g.theme.border, g.theme.strong, s.hover)
              or g.mix(g.alpha(g.theme.border, 0.8), g.theme.strong, s.hover * 0.7))
    if ref then
      paint_ingredient(g, ref, x, y, w, h)
    else
      g.text("+", x + w / 2, y + h / 2, "center", "regular", 16, g.mix(g.theme.faint, g.theme.dim, s.hover))
    end
  end
end

local function paint_output(id, count)
  return function(g, x, y, w, h)
    g.round(x, y, w, h, CELL_RADIUS, g.shade(g.theme.surface, 0.04))
    g.outline(x, y, w, h, CELL_RADIUS, 1.4, g.alpha(g.theme.accent, 0.55))
    if id and id ~= "" then paint_ingredient(g, id, x, y, w, h) end
    if count > 1 then
      local badge = "x" .. count
      g.badge(x + w - g.badge_width(badge) - 3, y + h - 12, badge)
    end
  end
end

local function paint_chip(ref)
  return function(g, x, y, w, h, s)
    g.round(x, y, w, h, h / 2, g.mix(g.theme.surface, g.theme.hover, s.hover))
    g.outline(x, y, w, h, h / 2, 1, g.mix(g.theme.border, g.theme.strong, s.hover * 0.6))
    local icon = h - 8
    g.picture(ref, x + 6, y + 4, icon, icon)
    local text = x + 6 + icon + 5
    g.fit(sb.short_label(ref), text, y + h / 2, x + w - text - 8, "regular", g.caption, g.mix(g.theme.dim, g.theme.text, s.hover))
  end
end

local function add_recipe(ui, recipes, session)
  recipes[#recipes + 1] = { ingredients = mason.list {}, outputCount = 1, alwaysSucceeds = false }
  session.selected = #recipes
  ui.edit()
end

local function delete_recipe(ui, recipes, session, index)
  if not recipes[index] then return end
  table.remove(recipes, index)
  session.selected = math.max(1, math.min(session.selected, #recipes))
  ui.edit()
end

local function duplicate_recipe(ui, recipes, session, index)
  table.insert(recipes, index + 1, sb.deep(recipes[index]))
  session.selected = index + 1
  ui.edit()
end

-- Puts an object on a tile, or adds one of it where the tile is the last, the "+".
local function put(ui, recipe, index, ref)
  if not ref or sb.blank(ref) then return end
  if recipe.ingredients[index] then replace(recipe, index, ref) else add(recipe, ref, 1) end
  mason.objects.used(ref)
  ui.edit()
end

local function remove(ui, recipe, index)
  table.remove(recipe.ingredients, index)
  ui.edit()
end

local function pick_for(ui, session, index)
  session.picking = index
  ui.pick("recipes", "Pick Ingredient")
end

local function draw_pills(ui, recipes, session)
  local width = math.max(1, ui.available())
  local per_row = math.max(1, math.floor((width + PILL_GAP) / (PILL_W + PILL_GAP)))
  local rows = #recipes // per_row + 1  -- with the "+" behind them
  local parts = {}
  local function place(i) return (i % per_row) * (PILL_W + PILL_GAP), i // per_row * (PILL_H + PILL_GAP) end
  for i = 1, #recipes do
    local x, y = place(i - 1)
    parts[i] = { id = "pill." .. i, x = x, y = y, w = PILL_W, h = PILL_H, selected = i == session.selected, paint = paint_pill("Recipe " .. i) }
  end
  local x, y = place(#recipes)
  parts[#parts + 1] = { id = "pill.add", x = x, y = y, w = PILL_H + 6, h = PILL_H, paint = paint_add_pill }
  local use = ui.strip("##recipe_pills", width, rows * (PILL_H + PILL_GAP) - PILL_GAP + 2, parts)
  if use.clicked == "pill.add" then
    add_recipe(ui, recipes, session)
  else
    session.selected = index_of(use.clicked, "pill.") or session.selected
  end
  local right = index_of(use.right, "pill.")
  if right then
    session.menu_recipe = right
    ui.open_popup("##recipe_pill_ctx")
  end
end

local HELP = {
  ["act.copy"] = "Copy this whole recipe.\nPaste it into any SBO's recipe editor.",
  ["act.dup"] = "Add a copy of this recipe",
  ["act.del"] = "Delete this recipe",
  safe = "On: crafting this by hand always works.\nOff: away from a workbench it can fail and use up the ingredients.",
  ["o.dec"] = "Output count - Shift+Click steps by 10",
  ["o.inc"] = "Output count - Shift+Click steps by 10",
}

local function draw_toolbar(ui, recipes, session)
  local recipe = recipes[session.selected]
  local width = math.max(1, ui.available())
  local label_w = LABEL_PAD + #"Output" * 6.8 + 6
  local stepper_w = label_w + SEGMENT + VALUE + SEGMENT
  local copy_w, paste_w, copy_of_w, delete_w = 56, 58, 92, 62
  local two_rows = stepper_w + TOOL_GAP + SAFE_W + TOOL_GAP + 12 + copy_w + paste_w + copy_of_w + delete_w + 18 > width
  local parts = {}
  local function part(id, x, y, w, h, paint, selected) parts[#parts + 1] = { id = id, x = x, y = y, w = w, h = h, paint = paint, selected = selected } end

  part("o.bg", 0, 0, stepper_w, TOOL_H, function(g, x, y, w, h)
    g.round(x, y, w, h, h / 2, g.alpha(g.theme.surface, 0.75))
    g.outline(x, y, w, h, h / 2, 1, g.theme.border)
    g.text("Output", x + LABEL_PAD, y + h / 2, "left", "regular", g.caption, g.theme.dim)
  end)
  local count = recipe.outputCount
  part("o.dec", label_w, 0, SEGMENT, TOOL_H, sb.paint_step("−", count > 1))
  part("o.val", label_w + SEGMENT, 0, VALUE, TOOL_H, function(g, x, y, w, h)
    g.text(tostring(count), x + w / 2, y + h / 2, "center", "medium", g.control, g.theme.text)
  end)
  part("o.inc", label_w + SEGMENT + VALUE, 0, SEGMENT, TOOL_H, sb.paint_step("+", true))
  local x = stepper_w + TOOL_GAP
  part("safe", x, 0, SAFE_W, TOOL_H, paint_pill("Never fails"), recipe.alwaysSucceeds)
  x = x + SAFE_W

  local ax, ay = 0, TOOL_H + 6
  if not two_rows then
    part("deco.sep", x + TOOL_GAP, 4, 1, TOOL_H - 8, function(g, px, py, w, h) g.fill(px, py, 1, h, g.theme.separator) end)
    ax, ay = x + TOOL_GAP + 12, 0
  end
  local can_paste = copied_recipe ~= nil
  part("act.copy", ax, ay, copy_w, TOOL_H, paint_action("Copy", true))
  part("act.paste", ax + copy_w + 6, ay, paste_w, TOOL_H, paint_action("Paste", can_paste))
  part("act.dup", ax + copy_w + paste_w + 12, ay, copy_of_w, TOOL_H, paint_action("Duplicate", true))
  part("act.del", ax + copy_w + paste_w + copy_of_w + 18, ay, delete_w, TOOL_H, paint_action("Delete", true))

  local use = ui.strip("##recipe_toolbar", width, two_rows and TOOL_H * 2 + 6 or TOOL_H, parts)
  if use.hovered == "act.paste" then
    ui.help(can_paste and "Replace this recipe with the copied one" or "Nothing copied yet")
  elseif HELP[use.hovered] then
    ui.help(HELP[use.hovered])
  end

  local step = ui.shift() and 10 or 1
  if use.clicked == "safe" then
    recipe.alwaysSucceeds = not recipe.alwaysSucceeds
    ui.edit()
  elseif use.clicked == "o.dec" then
    if count > 1 then
      recipe.outputCount = math.max(1, count - step)
      ui.edit()
    end
  elseif use.clicked == "o.inc" then
    recipe.outputCount = count + step
    ui.edit()
  elseif use.clicked == "act.copy" then
    copied_recipe = sb.deep(recipe)
  elseif use.clicked == "act.paste" and can_paste then
    recipes[session.selected] = sb.deep(copied_recipe)
    ui.edit()
  elseif use.clicked == "act.dup" then
    duplicate_recipe(ui, recipes, session, session.selected)
  elseif use.clicked == "act.del" then
    delete_recipe(ui, recipes, session, session.selected)
  end
end

-- What the keys do with the tile under the mouse; behind the last ingredient it is the "+".
local function cell_keys(ui, recipe, index)
  local e, ctrl = recipe.ingredients[index], ui.ctrl()
  if ctrl and e and ui.pressed("C") then copied_ingredient = e.item end
  if ctrl and ui.pressed("V") and copied_ingredient then
    put(ui, recipe, index, copied_ingredient)
  elseif e and (ui.pressed("Delete") or ui.pressed("Backspace")) then
    remove(ui, recipe, index)
  end
end

local function change_count(ui, recipe, index, by)
  local e = recipe.ingredients[index]
  local count = math.max(1, e.count + by)
  if count ~= e.count then
    e.count = count
    ui.edit()
  end
end

local function draw_ingredients(ui, recipe, session, asset)
  ui.text("Ingredients")
  ui.same_line()
  ui.dim("(click a tile to change it - Shift+Click - or + steps by 10 - right-click for more)")

  local tiles = #recipe.ingredients + 1
  local rows, columns = (tiles + PER_ROW - 1) // PER_ROW, math.min(PER_ROW, tiles)
  local grid_w, grid_h = columns * (CELL + CELL_GAP) - CELL_GAP, rows * (ROW_H + CELL_GAP) - CELL_GAP
  local output_x = PAD + grid_w + ARROW + 8
  local parts = {}
  local function part(id, x, y, w, h, paint) parts[#parts + 1] = { id = id, x = x, y = y, w = w, h = h, paint = paint } end
  for i = 1, tiles do
    local x, y = PAD + (i - 1) % PER_ROW * (CELL + CELL_GAP), PAD + (i - 1) // PER_ROW * (ROW_H + CELL_GAP)
    local e = recipe.ingredients[i]
    if e then
      local count, below = tostring(e.count), y + CELL + 4
      part("cell." .. i, x, y, CELL, CELL, paint_cell(e.item))
      part("dec." .. i, x, below, 18, COUNT_H, sb.paint_step("−", e.count > 1))
      part("count." .. i, x + 18, below, CELL - 36, COUNT_H, function(g, px, py, w, h)
        g.text(count, px + w / 2, py + h / 2, "center", "medium", g.control, g.theme.text)
      end)
      part("inc." .. i, x + CELL - 18, below, 18, COUNT_H, sb.paint_step("+", true))
    else
      part("cell.add", x, y, CELL, CELL, paint_cell(nil))
    end
  end
  part("deco.arrow", PAD + grid_w + 4, PAD + CELL / 2 - 14, ARROW, 28, function(g, x, y, w, h)
    g.text("→", x + w / 2, y + h / 2, "center", "medium", 20, g.theme.dim)
  end)
  part("deco.out", output_x, PAD, CELL, CELL, paint_output(asset.id, recipe.outputCount))

  local use = ui.strip("##recipe_grid", output_x + CELL + PAD, grid_h + PAD * 2, parts)
  local hovered = use.hovered == "cell.add" and tiles or index_of(use.hovered, "cell.")
  if hovered and hovered < tiles then
    ui.help(mason.objects.describe(recipe.ingredients[hovered].item) .. "\nCtrl+C copy - Ctrl+V paste - Del remove")
  end
  local right = index_of(use.right, "cell.")
  if right then
    session.menu_cell = right
    ui.open_popup("##recipe_cell_ctx")
  end
  local step = ui.shift() and 10 or 1
  local less, more, cell = index_of(use.clicked, "dec."), index_of(use.clicked, "inc."), index_of(use.clicked, "cell.")
  if less then
    change_count(ui, recipe, less, -step)
  elseif more then
    change_count(ui, recipe, more, step)
  elseif cell or use.clicked == "cell.add" then
    pick_for(ui, session, cell or tiles)
  end
  -- Last: the keys can take a row away.
  if hovered then cell_keys(ui, recipe, hovered) end
end

local function draw_recent(ui, recipe)
  local recent = mason.objects.recent()
  ui.text("Recent ingredients")
  ui.same_line()
  ui.dim("(click one to add it)")
  if #recent == 0 then
    ui.dim("Pick ingredients to build your palette.")
    return
  end
  local width = math.max(1, ui.available())
  local parts = {}
  for i = 1, math.min(#recent, math.max(1, math.floor((width + CHIP_GAP) / (CHIP_W + CHIP_GAP)))) do
    parts[i] = { id = "chip." .. i, x = (i - 1) * (CHIP_W + CHIP_GAP), y = 0, w = CHIP_W, h = CHIP_H, paint = paint_chip(recent[i]) }
  end
  local use = ui.strip("##recipe_recent", width, CHIP_H + 2, parts)
  local hovered, clicked = index_of(use.hovered, "chip."), index_of(use.clicked, "chip.")
  if hovered then ui.help(recent[hovered]) end
  if clicked then put(ui, recipe, #recipe.ingredients + 1, recent[clicked]) end
end

local function draw_menus(ui, recipes, recipe, session)
  ui.popup("##recipe_cell_ctx", function()
    local index = session.menu_cell
    local e = recipe.ingredients[index]
    if not e then return end
    if ui.menu_item("Pick ingredient...") then pick_for(ui, session, index) end
    if ui.menu_item("Copy", "Ctrl+C") then copied_ingredient = e.item end
    local paste = ui.menu_item(copied_ingredient and "Paste " .. sb.short_label(copied_ingredient) or "Paste", "Ctrl+V", copied_ingredient ~= nil)
    ui.separator()
    if ui.menu_item("Remove", "Del") then
      remove(ui, recipe, index)
    elseif paste then
      put(ui, recipe, index, copied_ingredient)
    end
  end)
  ui.popup("##recipe_pill_ctx", function()
    local index = session.menu_recipe
    if not recipes[index] then return end
    if ui.menu_item("Duplicate") then duplicate_recipe(ui, recipes, session, index) end
    if ui.menu_item("Copy recipe") then copied_recipe = sb.deep(recipes[index]) end
    ui.separator()
    if ui.menu_item("Delete") then delete_recipe(ui, recipes, session, index) end
  end)
end

mason.form("recipes", {
  load = function(all, asset) return read_recipes(all.recipes) end,

  draw = function(ui, recipes, asset)
    local session = sb.session("recipes", asset, { selected = 1 })
    local picked = ui.picked("recipes")
    if picked and recipes[session.selected] then put(ui, recipes[session.selected], session.picking, picked) end

    draw_pills(ui, recipes, session)
    if #recipes == 0 then
      ui.gap(4)
      ui.dim("No recipes yet - add one to define how this object is crafted.")
      return
    end
    session.selected = math.max(1, math.min(session.selected, #recipes))
    ui.gap(4)
    draw_toolbar(ui, recipes, session)
    ui.gap(6)
    local recipe = recipes[session.selected]
    if not recipe then return end  -- that was the last one
    draw_ingredients(ui, recipe, session, asset)
    if #recipe.ingredients == 0 then ui.dim("A recipe without ingredients is not saved.") end
    ui.gap(8)
    draw_recent(ui, recipe)
    draw_menus(ui, recipes, recipe, session)
  end,

  write = function(recipes, all, asset)
    local assembly = {}
    for _, r in ipairs(recipes) do
      if #r.ingredients > 0 then
        local ingredients = {}
        for i, e in ipairs(r.ingredients) do ingredients[i] = sb.record(INGREDIENT, e, sb.copy(e.kept)) end
        assembly[#assembly + 1] = sb.record(RECIPE, { ingredients = ingredients, outputCount = r.outputCount, alwaysSucceeds = r.alwaysSucceeds or nil },
                                            sb.copy(r.kept))
      end
    end
    if #assembly == 0 then
      all.recipes = nil
      return
    end
    all.recipes = sb.record({ "assembly" }, { assembly = assembly }, all.recipes)
    all.recipes.shaped = nil
  end,
})
