-- "Smelting" and "Fuel Table": what a furnace makes an object of, and what burns in one.
local sb = stonebreak

-- Smelting --------------------------------------------------------------------------------------------------------------------------------

local SMELTING = { "input", "outputCount" }

-- A tile with an object's picture that asks for another when it is pressed; true: it was cleared.
local function object_tile(ui, id, ref, label, help, key)
  local pressed = ui.tile(id, ref or "", sb.TILE, ref and label or "+")
  if ui.hovered() then ui.help(help) end
  local right = ui.right_clicked()
  if pressed then ui.pick(key, "Pick Ingredient") end
  return pressed, right and ref ~= nil
end

local function smelting_label(ref)
  local name = sb.short_label(ref)
  return #name > 7 and name:sub(1, 6) .. ".." or name
end

mason.form("smelting", {
  load = function(all, asset)
    local out = {}
    for _, r in ipairs(sb.table((sb.table(all.smeltingRecipes) or {}).recipes) or {}) do
      local row = sb.table(r) or {}
      local input, count = sb.text(row.input, ""), sb.integer(row.outputCount, 1)
      if not sb.blank(input) and count >= 1 then out[#out + 1] = { inputObjectId = input, outputCount = count, kept = sb.kept(row, SMELTING) } end
    end
    return mason.list(out)
  end,

  draw = function(ui, recipes, asset)
    local session = sb.session("smelting", asset)
    local picked = ui.picked("smelting")
    if picked and recipes[session.picking] then
      recipes[session.picking].inputObjectId = picked
      if picked ~= "" then mason.objects.used(picked) end
      ui.edit()
    end

    if #recipes == 0 then
      ui.dim("No smelting recipes - this object cannot be smelted into.")
    else
      ui.text("Smelting recipes (" .. #recipes .. ")")
    end
    ui.dim("This SBO is the output; each input is referenced by objectId.")
    ui.gap(6)
    ui.separator()
    ui.gap(4)

    local gone
    for i, r in ipairs(recipes) do
      ui.scope("smelt_" .. i, function()
        ui.rounding(6, function()
          local ref = not sb.blank(r.inputObjectId) and r.inputObjectId or nil
          local pressed, cleared = object_tile(ui, "##smelt_in", ref, ref and smelting_label(ref), ref
              and mason.objects.describe(ref) .. "\nClick to change - right-click to clear" or "Click to pick the smelting input", "smelting")
          if pressed then session.picking = i end
          if cleared then
            r.inputObjectId = ""
            ui.edit()
          end
          ui.same_line()
          ui.text(" -> ")
          ui.same_line()
          if asset.id ~= "" and ui.picture(asset.id, sb.TILE - 8) then
            if ui.hovered() then ui.help(asset.id) end
            ui.same_line()
          end
          ui.text("x")
          ui.same_line()
          ui.width(84)
          local count = ui.int("##smelt_oc", r.outputCount)
          if count then
            r.outputCount = math.max(1, count)
            ui.edit()
          end
          ui.same_line()
          if ui.soft_danger("Remove", 70) then gone = i end
        end)
        ui.gap(6)
      end)
    end
    if gone then
      table.remove(recipes, gone)
      ui.edit()
    end
    if ui.button("+ Add smelting recipe") then
      recipes[#recipes + 1] = { inputObjectId = "", outputCount = 1 }
      ui.edit()
    end
  end,

  write = function(recipes, all, asset)
    local out = {}
    for _, r in ipairs(recipes) do
      if not sb.blank(r.inputObjectId) then
        out[#out + 1] = sb.record(SMELTING, { input = r.inputObjectId, outputCount = math.max(1, r.outputCount) }, sb.copy(r.kept))
      end
    end
    all.smeltingRecipes = #out > 0 and sb.record({ "recipes" }, { recipes = out }, all.smeltingRecipes) or nil
  end,
})

-- Fuel table: how long other objects and whole dictionaries burn; the furnace has the game's -----------------------------------------------------

local FUEL = { "ingredient", "burnTicks" }

mason.form("fuel_table", {
  load = function(all, asset)
    local out = {}
    for _, r in ipairs(sb.table((sb.table(all.fuelTable) or {}).entries) or {}) do
      local row = sb.table(r) or {}
      local ref, ticks = sb.text(row.ingredient, ""), sb.integer(row.burnTicks, 0)
      if not sb.blank(ref) and ticks >= 1 then out[#out + 1] = { ingredient = sb.trim(ref), burnTicks = ticks, kept = sb.kept(row, FUEL) } end
    end
    return mason.list(out)
  end,

  draw = function(ui, rows, asset)
    local session = sb.session("fuel_table", asset)
    local picked = ui.picked("fuel_table")
    if picked and rows[session.picking] then
      rows[session.picking].ingredient = picked
      ui.edit()
    end

    ui.dim("Burn times for other objects or whole dictionaries (e.g. #stonebreak:logs).")
    ui.dim("An object's own fuel value (Game Properties) wins. 200 ticks = 1 smelt.")
    ui.gap(4)
    ui.separator()
    ui.gap(4)
    if #rows == 0 then ui.dim("No fuel table entries.") end

    local gone
    for i, r in ipairs(rows) do
      ui.scope("fuel_" .. i, function()
        local ref = not sb.blank(r.ingredient) and r.ingredient or nil
        local pressed = object_tile(ui, "##fuel_in", ref, ref and sb.strip_dictionary(ref), ref and mason.objects.describe(ref) .. "\nClick to change"
            or "Click to pick an object or dictionary", "fuel_table")
        if pressed then session.picking = i end
        ui.same_line()
        ui.group(function()
          ui.text(ref or "(no ingredient)")
          ui.width(sb.INPUT)
          local ticks = ui.int("Burn ticks", r.burnTicks)
          if ticks then
            r.burnTicks = math.max(1, ticks)
            ui.edit()
          end
          ui.same_line()
          if ui.small_button("Remove") then gone = i end
        end)
      end)
    end
    if gone then
      table.remove(rows, gone)
      ui.edit()
    end
    ui.gap(4)
    if ui.button("Add fuel entry") then
      rows[#rows + 1] = { ingredient = "", burnTicks = 300 }
      ui.edit()
    end
  end,

  write = function(rows, all, asset)
    local out = {}
    for _, r in ipairs(rows) do
      if not sb.blank(r.ingredient) then
        out[#out + 1] = sb.record(FUEL, { ingredient = sb.trim(r.ingredient), burnTicks = math.max(1, r.burnTicks) }, sb.copy(r.kept))
      end
    end
    all.fuelTable = #out > 0 and sb.record({ "entries" }, { entries = out }, all.fuelTable) or nil
  end,
})
