-- "Game Properties" of the editor and of an export, "Rendering" and the entity type on "Metadata".
local sb = stonebreak

-- gameProperties --------------------------------------------------------------------------------------------------------------------------

local PROPERTIES = { "numericId", "hardness", "solid", "breakable", "atlasX", "atlasY", "flower", "stackable", "maxStackSize", "category", "placeable",
                     "material", "requiredTier", "facing" }

-- f: numbers and texts as they are in the form.
function sb.write_properties(all, f)
  local hardness = sb.float(f.hardness)
  all.gameProperties = sb.record(PROPERTIES, {
    numericId = f.numericId,
    hardness = hardness == math.huge and "Infinity" or hardness == -math.huge and "-Infinity" or hardness,
    solid = f.solid,
    breakable = f.breakable,
    atlasX = f.atlasX,
    atlasY = f.atlasY,
    flower = f.flower,
    stackable = f.stackable,
    maxStackSize = f.maxStackSize,
    category = sb.trim(f.category),
    placeable = f.placeable,
    material = sb.normal_material(f.material),
    requiredTier = f.requiredTier > 0 and f.requiredTier or nil,
    facing = f.facing or nil,
  }, all.gameProperties)
end

local function clean_dictionary(v)
  local id = type(v) == "string" and sb.strip_dictionary(v) or ""
  return id ~= "" and id or nil
end

local function clean_tag(v)
  local tag = type(v) == "string" and sb.trim(v) or ""
  return tag ~= "" and tag or nil
end

local function check_box(ui, label, form, field)
  local on = ui.checkbox(label, form[field])
  if on ~= nil then
    form[field] = on
    ui.edit()
  end
end

local function int_field(ui, label, form, field)
  ui.width(sb.INPUT)
  local n = ui.int(label, form[field])
  if n ~= nil then
    form[field] = n
    ui.edit()
  end
end

local function add_once(ui, list, value)
  if value ~= "" and not sb.contains(list, value) then
    list[#list + 1] = value
    ui.edit()
  end
end

local function draw_dictionaries(ui, form, asset)
  local session = sb.session("dictionaries", asset)
  ui.heading("Dictionaries")
  if #form.dictionaries == 0 then ui.dim("Not in any dictionary.") end
  for i, id in ipairs(form.dictionaries) do
    if ui.small_button("x##dict_rm_" .. i) then
      table.remove(form.dictionaries, i)
      ui.edit()
      break
    end
    ui.same_line()
    ui.text(sb.dictionary(id))
    local others = 0
    for _, member in ipairs(mason.objects.members(id)) do
      if member ~= asset.id then others = others + 1 end
    end
    ui.same_line()
    ui.dim(others == 0 and "(no other members)" or "(+" .. others .. " other member" .. (others == 1 and ")" or "s)"))
  end
  local new = sb.adding_field(ui, "##dict_new", "e.g. stonebreak:wooden_planks", session, "Add##dict_add")
  if new then add_once(ui, form.dictionaries, sb.strip_dictionary(new)) end
  ui.same_line()
  ui.width(sb.COMBO)
  ui.combo("##dict_known", "Known", function()
    for _, id in ipairs(mason.objects.groups()) do
      if ui.selectable(sb.dictionary(id), sb.contains(form.dictionaries, id)) then add_once(ui, form.dictionaries, sb.strip_dictionary(id)) end
    end
  end)
  ui.dim("Recipes use a dictionary as \"#id\" in a slot: any member fits.")
end

local function draw_connect_tags(ui, form, asset)
  local session = sb.session("connect_tags", asset)
  ui.heading("Connect Tags")
  if #form.connectTags == 0 then ui.dim("No connect tags.") end
  for i, tag in ipairs(form.connectTags) do
    if ui.small_button("x##ctag_rm_" .. i) then
      table.remove(form.connectTags, i)
      ui.edit()
      break
    end
    ui.same_line()
    ui.text(tag)
  end
  local new = sb.adding_field(ui, "##ctag_new", "e.g. stonebreak:fence_connectable", session, "Add##ctag_add")
  if new then add_once(ui, form.connectTags, sb.trim(new)) end
  ui.dim("Neighbour Shapes conditions test a neighbour for these as \"tag:<id>\".")
end

local function draw_fuel(ui, form)
  ui.text("Fuel")
  ui.same_line()
  ui.dim("(declares this SBO's own item as furnace fuel)")
  check_box(ui, "Is a fuel", form, "isFuel")
  if form.isFuel then
    ui.width(sb.INPUT)
    local ticks = ui.int("Burn ticks per unit", form.fuelBurnTicks)
    if ticks then
      form.fuelBurnTicks = math.max(1, ticks)
      ui.edit()
    end
    ui.dim("200 ticks = 1 smelt. Coal-tier is typically 1600 (8 smelts).")
  end
end

local function draw_break_times(ui, form)
  local material = sb.normal_material(form.material)
  ui.gap(2)
  if not form.breakable then
    ui.dim("Not breakable: no tool can break this block.")
    return
  end
  local tools = sb.mining().tools
  local function row(name, tier, seconds, no_bonus)
    local time = sb.finite(seconds) and sb.fixed(seconds, 2) .. " s" or "unbreakable"
    ui.row()
    ui.cell()
    if no_bonus then ui.dim(name) else ui.text(name) end
    ui.cell()
    ui.dim(tier)
    ui.cell()
    if no_bonus then ui.dim(time .. "  (no bonus)") else ui.text(time) end
  end
  ui.table("##break_preview", { columns = { "Breaking with", "Tier", "Break time" }, flags = { "inner_h", "stretch" } }, function()
    row("Bare hands", "-", form.hardness, false)
    for _, known in ipairs(tools) do
      row(known.name, sb.tier_name(known.tool.tier), sb.break_seconds(known.tool, material, form.requiredTier, form.hardness),
          not sb.works_on(known.tool, material, form.requiredTier))
    end
  end)
  if #tools == 0 then
    ui.dim("No mining tools found on disk.")
  elseif not material then
    ui.dim("No material: every tool breaks this block at bare-hand speed.")
  end
end

local function draw_mining(ui, form)
  ui.heading("Mining")
  ui.width(sb.NAME)
  local material = ui.input("##material", form.material, "e.g. stone")
  ui.same_line()
  ui.width(sb.COMBO)
  ui.combo("Material", "Known", function()
    if ui.selectable("(none)", sb.blank(form.material)) then material = "" end
    for _, known in ipairs(sb.mining().materials) do
      if ui.selectable(known, known == sb.trim(form.material)) then material = known end
    end
  end)
  if material then
    form.material = material
    ui.edit()
  end
  ui.width(sb.INPUT)
  local tier = ui.int("Required Tier", form.requiredTier)
  if tier then
    form.requiredTier = math.max(0, tier)
    ui.edit()
  end
  ui.same_line()
  ui.dim(form.requiredTier == 0 and "(any tool)" or "(" .. sb.tier_name(form.requiredTier) .. " or better)")
  draw_break_times(ui, form)
end

mason.form("game_properties", {
  load = function(all, asset)
    local gp = sb.table(all.gameProperties)
    local p = gp or {}
    local fuel = sb.table(all.fuel)
    local ticks = fuel and sb.integer(fuel.burnTicks, 0) or 0
    local category = sb.text(p.category, "")
    if not gp then category = "" elseif sb.blank(category) then category = "BLOCKS" end
    return {
      hasGameProperties = gp ~= nil,
      numericId = sb.integer(p.numericId, -1),
      hardness = sb.float(sb.double(p.hardness, 1.0)),
      solid = sb.boolean(p.solid, true),
      breakable = sb.boolean(p.breakable, true),
      atlasX = sb.integer(p.atlasX, -1),
      atlasY = sb.integer(p.atlasY, -1),
      flower = sb.boolean(p.flower, false),
      stackable = sb.boolean(p.stackable, false),
      maxStackSize = sb.integer(p.maxStackSize, 64),
      category = category,
      placeable = sb.boolean(p.placeable, true),
      facing = sb.boolean(p.facing, false),
      material = sb.normal_material(sb.text(p.material, "")) or "",
      requiredTier = math.max(0, sb.tier(p.requiredTier)),
      isFuel = ticks > 0,
      fuelBurnTicks = ticks > 0 and ticks or 1600,
      dictionaries = sb.distinct(all.dictionaries, clean_dictionary),
      connectTags = sb.distinct(all.connectTags, clean_tag),
    }
  end,

  draw = function(ui, form, asset)
    check_box(ui, "Has gameProperties block", form, "hasGameProperties")
    if not form.hasGameProperties then
      ui.dim("This SBO has no gameProperties block (legacy 1.0).")
      ui.gap(4)
      draw_dictionaries(ui, form, asset)
      draw_connect_tags(ui, form, asset)
      draw_fuel(ui, form)
      return
    end

    ui.heading("Identity")
    int_field(ui, "Numeric ID", form, "numericId")
    ui.same_line()
    if ui.small_button("Taken IDs...##editor_taken") then ui.taken_ids(asset.type) end
    sb.number_hint(ui, asset, form.numericId)

    ui.heading("World")
    ui.width(sb.INPUT)
    local hardness = ui.number("Hardness", form.hardness, 0, 0, "%.3f")
    if hardness then
      form.hardness = hardness
      ui.edit()
    end
    check_box(ui, "Solid", form, "solid")
    ui.same_line(160)
    check_box(ui, "Breakable", form, "breakable")
    ui.same_line(320)
    check_box(ui, "Placeable", form, "placeable")

    if asset.type == "block" then
      check_box(ui, "Faces placer", form, "facing")
      if ui.hovered() then
        ui.help("Placed, the block turns its front (the model's -Z side, Open Mason's front) toward whoever placed it.\n"
                .. "Stored per block and synced to every player. Leave off for blocks with their own\n"
                .. "facing rules (stairs, doors, torches, the spiked wall).")
      end
      draw_mining(ui, form)
    end

    ui.heading("Rendering")
    int_field(ui, "Atlas X", form, "atlasX")
    ui.same_line(240)
    int_field(ui, "Atlas Y", form, "atlasY")
    check_box(ui, "Flower", form, "flower")
    ui.dim("Render layer and transparency are on the Metadata tab.")

    ui.heading("Item")
    check_box(ui, "Stackable", form, "stackable")
    ui.same_line(160)
    int_field(ui, "Max Stack Size", form, "maxStackSize")
    ui.width(sb.INPUT)
    local category = ui.input("Category", form.category)
    if category then
      form.category = category
      ui.edit()
    end
    draw_dictionaries(ui, form, asset)
    draw_connect_tags(ui, form, asset)
    ui.gap(4)
    draw_fuel(ui, form)
  end,

  write = function(form, all, asset)
    if form.hasGameProperties then sb.write_properties(all, form) else all.gameProperties = nil end
    all.fuel = form.isFuel and sb.record({ "burnTicks" }, { burnTicks = math.max(1, form.fuelBurnTicks) }, all.fuel) or nil
    local dictionaries, tags = sb.distinct(form.dictionaries, clean_dictionary), sb.distinct(form.connectTags, clean_tag)
    all.dictionaries = #dictionaries > 0 and dictionaries or nil
    all.connectTags = #tags > 0 and tags or nil
  end,
})

-- An export: the number, and what a new object of that type begins with ---------------------------------------------------------------------

-- The first tile of the texture atlas that no picture baked into it and no block has, row by row.
function sb.free_atlas_tile()
  if #mason.objects.list() == 0 then return -1, -1 end  -- no game
  -- The game's is an empty file by now, and may as well be missing: 16 x 16 tiles, and none baked in.
  local atlas = sb.table(mason.objects.json("texture atlas/atlas_metadata.json")) or {}
  local tile = math.max(1, sb.integer(atlas.textureSize, 16))
  local size = sb.table(atlas.atlasSize) or {}
  local columns = math.max(1, sb.integer(size.width, 256) // tile)
  local rows = math.max(1, sb.integer(size.height, 256) // tile)
  local taken = {}
  for _, entry in pairs(sb.table(atlas.textures) or {}) do
    local x, y = sb.integer(entry.x, -1), sb.integer(entry.y, -1)
    if x >= 0 and y >= 0 then
      local w, h = math.max(1, sb.integer(entry.width, tile)), math.max(1, sb.integer(entry.height, tile))
      for row = y // tile, math.min(rows - 1, (y + h - 1) // tile) do
        for column = x // tile, math.min(columns - 1, (x + w - 1) // tile) do taken[row * columns + column] = true end
      end
    end
  end
  for _, o in ipairs(mason.objects.values(sb.pointers("gameProperties"))) do
    if o.file == "sbo" and o.type:lower() == "block" and type(o.value) == "table" then
      local column, row = sb.integer(o.value.atlasX, -1), sb.integer(o.value.atlasY, -1)
      if column >= 0 and row >= 0 and column < columns and row < rows then taken[row * columns + column] = true end
    end
  end
  for i = 0, rows * columns - 1 do
    if not taken[i] then return i % columns, i // columns end
  end
  return -1, -1
end

-- "block", "item" or "": the numbers an object has to be unique among.
local function numbered(asset) return mason.objects.number(asset.type) and asset.type or "" end

-- Another type has other numbers: the next free one of those.
local function suggest(form, asset)
  local kind = numbered(asset)
  if form.suggestedFor == kind then return form.numericId end
  form.suggestedFor = kind
  form.numericId = kind == "" and -1 or mason.objects.number(kind).next
  return form.numericId, true
end

-- A block's number is in saved chunks, and an item that is a sprite is found by it.
local function number_required(asset) return asset.type == "block" or (not asset.model and asset.type == "item") end

mason.form("export_game_properties", {
  load = function(all, asset)
    local form = { numericId = -1 }
    suggest(form, asset)
    return form
  end,

  draw = function(ui, form, asset)
    local block, item = asset.type == "block", asset.type == "item"
    local _, new = suggest(form, asset)
    if new then ui.edit() end
    ui.heading("Identity")
    int_field(ui, "Numeric ID", form, "numericId")
    ui.same_line()
    if ui.small_button("Taken IDs...##exp_taken") then ui.taken_ids(asset.type) end
    if number_required(asset) then
      ui.dim(block and "Required for blocks - unique across all blocks (chunk saves reference it)."
             or "Required for sprite items - unique across all items (ItemRegistry keys on it).")
    else
      ui.dim(item and "Unique across all items; -1 skips the gameProperties block."
             or "Optional for this object type; -1 skips the gameProperties block.")
    end
    sb.number_hint(ui, asset, form.numericId)

    ui.heading("Defaults")
    ui.dim(not asset.model and "Hardness 0, not solid, CUTOUT layer, max stack 64, TOOLS category, no atlas tile."
           or block and "Hardness 1.0, solid, breakable, OPAQUE layer, first free atlas tile."
           or "Hardness 1.0, stackable x64, MATERIALS category.")
    ui.dim("Everything else (recipes, smelting, sounds, drops) is authored in the")
    ui.dim("SBO Editor, which opens automatically after the export.")
  end,

  check = function(form, asset)
    if number_required(asset) and suggest(form, asset) <= 0 then
      return asset.type == "block" and "Numeric ID must be > 0 for blocks (required for chunk save references)"
             or "Numeric ID must be > 0 for items (required for ItemRegistry to load this SBO)"
    end
  end,

  write = function(form, all, asset)
    local number = suggest(form, asset)
    if number < 0 then
      all.gameProperties = nil
      return
    end
    local block = asset.type == "block"
    local x, y = -1, -1
    if block and asset.model then x, y = sb.free_atlas_tile() end
    sb.write_properties(all, {
      numericId = number,
      hardness = asset.model and 1.0 or 0.0,
      solid = asset.model and block,
      breakable = true,
      atlasX = x,
      atlasY = y,
      flower = false,
      stackable = asset.model,
      maxStackSize = 64,
      category = not asset.model and "TOOLS" or block and "BLOCKS" or "MATERIALS",
      placeable = asset.model and block,
      requiredTier = 0,
    })
  end,
})

-- Rendering -------------------------------------------------------------------------------------------------------------------------------

local LAYERS = { "OPAQUE", "CUTOUT", "TRANSLUCENT" }
local RENDERING = { "renderLayer", "transparent" }

local function gameplay(all)
  local extensions = sb.table(all.extensions)
  return extensions and sb.table(extensions["stonebreak:gameplay"])
end

mason.form("rendering", {
  -- all: the whole manifest. Older files say it in their gameProperties.
  load = function(all, asset)
    local data = gameplay(all)
    local from = sb.table(all.rendering) or sb.table(all.gameProperties) or data and sb.table(data.gameProperties) or {}
    local layer = sb.trim(sb.text(from.renderLayer, "")):upper()
    return { layer = sb.contains(LAYERS, layer) and layer or LAYERS[1], transparent = sb.boolean(from.transparent, false) }
  end,

  draw = function(ui, form, asset)
    ui.width(sb.INPUT)
    ui.combo("Render Layer", form.layer, function()
      for _, layer in ipairs(LAYERS) do
        if ui.selectable(layer, layer == form.layer) and layer ~= form.layer then
          form.layer = layer
          ui.edit()
        end
      end
    end)
    ui.same_line()
    check_box(ui, "Transparent", form, "transparent")
  end,

  write = function(form, all, asset)
    all.rendering = sb.record(RENDERING, { renderLayer = form.layer, transparent = form.transparent }, all.rendering)
    local data = gameplay(all)
    for _, old in pairs { sb.table(all.gameProperties) or false, data and sb.table(data.gameProperties) or false } do
      if old then old.renderLayer, old.transparent = nil, nil end
    end
  end,
})

-- Nothing to choose in an export: a sprite with game properties is cut out. Runs after the section that writes those.
mason.form("export_rendering", {
  write = function(form, all, asset)
    local data = gameplay(all)
    if not asset.model and data and data.gameProperties then
      all.rendering = sb.record(RENDERING, { renderLayer = "CUTOUT", transparent = true }, all.rendering)
    end
  end,
})

-- The type of an entity (SbeEntityKind) -----------------------------------------------------------------------------------------------------

local ENTITIES = { { "mob", "Mob" }, { "npc", "NPC" }, { "projectile", "Projectile" }, { "vehicle", "Vehicle" }, { "other", "Other" } }

sb.ENTITIES = {}
for i, kind in ipairs(ENTITIES) do sb.ENTITIES[i] = kind[1] end

local function entity(id)
  for _, kind in ipairs(ENTITIES) do
    if kind[1] == id then return kind end
  end
  return ENTITIES[1]
end

mason.form("entity_type", {
  load = function(all, asset)
    if asset.exporting then return { id = ENTITIES[1][1] } end
    return { id = entity(sb.trim(sb.text(all.entityType, "")):lower())[1] }
  end,

  draw = function(ui, form, asset)
    ui.combo("Entity Type", entity(form.id)[2], function()
      for _, kind in ipairs(ENTITIES) do
        if ui.selectable(kind[2], kind[1] == form.id) and kind[1] ~= form.id then
          form.id = kind[1]
          ui.edit()
        end
      end
    end)
  end,

  write = function(form, all, asset) all.entityType = entity(form.id)[1] end,
})
