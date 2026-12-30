-- What agents read of SBOs and SBEs and what they may write (mason.agent, plugins.md "Tools for agents"): the shapes and the refusals are those of the
-- Java tools (AssetExportBuilder, SboDraft, SbeDraft), so what an agent learned there holds here. How a section lies in the file is the forms' business.
local sb = stonebreak
local null, list = mason.null, mason.list

local GAMEPLAY = "stonebreak:gameplay"

local function refuse(why) error(why, 0) end

-- Fields an agent gives. What is not there, null or of another kind counts as left out -----------------------------------------------------

local function given(v) return v ~= nil and v ~= null end
local function is_list(v) return type(v) == "table" and (#v > 0 or (getmetatable(v) or {}).__name == "list") end
local function rows(v) return given(v) and type(v) == "table" and v or {} end
local function object(v) return given(v) and type(v) == "table" and not is_list(v) and v or {} end

local function text(v, usual)
  if not given(v) then return usual end
  local s = sb.trim(sb.text(v, ""))
  return s ~= "" and s or usual
end

local function number(v, usual)
  if type(v) == "number" then return v + 0.0 end
  if type(v) == "boolean" then return v and 1.0 or 0.0 end
  if type(v) == "string" then return ({ Infinity = math.huge, ["-Infinity"] = -math.huge })[sb.trim(v)] or tonumber(v) or usual end
  return usual
end

local function int(v, usual)
  local n = number(v, nil)
  return n and sb.integer(n) or usual
end

local function flag(v, usual)
  if type(v) == "boolean" then return v end
  if type(v) == "number" then return v ~= 0 end
  if v == "true" or v == "false" then return v == "true" end
  return usual
end

local function tier(v, where)
  local s = type(v) ~= "table" and sb.trim(sb.text(v, "")):lower() or ""
  if s == "wooden" then s = "wood" end
  local n = type(v) == "number" and sb.integer(v) or s:find("^[+-]?%d+$") and math.tointeger(tonumber((s:gsub("^%+", "")))) or -1
  for i, name in ipairs(sb.TIERS) do
    if name == s then n = i - 1 end
  end
  if n < 0 then refuse("invalid_params: " .. where .. " '" .. sb.text(v, "null") .. "' — use an int >= 0 or one of [" .. table.concat(sb.TIERS, ", ") .. "]") end
  return n
end

-- What a section refuses, with its name in front.
local function within(section, read, ...)
  local good, out = pcall(read, ...)
  if not good then refuse("invalid_params: " .. section .. " — " .. tostring(out)) end
  return out
end

-- Properties ------------------------------------------------------------------------------------------------------------------------------

-- `p`, the fields of the form, with what `g` says.
local function take_properties(p, g)
  p.numericId = int(g.numericId, p.numericId)
  p.hardness = sb.float(number(g.hardness, p.hardness))
  p.solid = flag(g.solid, p.solid)
  p.breakable = flag(g.breakable, p.breakable)
  p.atlasX = int(g.atlasX, p.atlasX)
  p.atlasY = int(g.atlasY, p.atlasY)
  p.flower = flag(g.flower, p.flower)
  p.stackable = flag(g.stackable, p.stackable)
  p.maxStackSize = int(g.maxStackSize, p.maxStackSize)
  p.category = text(g.category, p.category):upper()
  p.placeable = flag(g.placeable, p.placeable)
  if g.material ~= nil then p.material = text(g.material, "") end
  if g.requiredTier ~= nil then p.requiredTier = tier(g.requiredTier, "gameProperties.requiredTier") end
  p.facing = flag(g.facing, p.facing)
  return p
end

-- Of something new: a block, another object with a model, or a sprite.
local function usual_properties(block, sprite, numericId, g)
  local x, y = -1, -1
  if block and not (int(g.atlasX, nil) and int(g.atlasY, nil)) then x, y = sb.free_atlas_tile() end
  return {
    numericId = numericId,
    hardness = sprite and 0.0 or 1.0,
    solid = block,
    breakable = true,
    atlasX = x,
    atlasY = y,
    flower = false,
    stackable = not sprite,
    maxStackSize = 64,
    category = sprite and "TOOLS" or block and "BLOCKS" or "MATERIALS",
    placeable = block,
    material = "",
    requiredTier = 0,
    facing = false,
  }
end

local function take_rendering(form, g)
  form.layer = text(g.renderLayer, form.layer):upper()
  form.transparent = flag(g.transparent, form.transparent)
end

-- Drops -----------------------------------------------------------------------------------------------------------------------------------

local function drop(v)
  local e = object(v)
  local id = text(e.objectId, text(e.item, ""))
  local least = int(e.min, int(e.minCount, 1))
  local most = int(e.max, int(e.maxCount, least))
  local chance = sb.f32(number(e.chance, 1.0))
  if id == "" then refuse("objectId cannot be blank") end
  if least < 0 then refuse("minCount must be >= 0, got " .. least) end
  if most < least then refuse("maxCount must be >= minCount, got " .. most .. " < " .. least) end
  if not (chance >= 0 and chance <= 1) then refuse("chance must be in [0,1], got " .. sb.float_text(chance)) end
  return { objectId = id, min = least, max = most, chancePct = sb.float(chance * 100) }
end

local function drop_lines(v)
  local out = {}
  for i, e in ipairs(rows(v)) do out[i] = drop(e) end
  return list(out)
end

-- The form of a `drops` field: a list, or {drops, toolOverrides}.
local function drops_form(v)
  if not given(v) then return { enabled = false, defaults = list {}, overrides = list {} } end
  local form = { enabled = true, defaults = drop_lines(is_list(v) and v or object(v).drops), overrides = list {} }
  for i, t in ipairs(is_list(v) and {} or rows(object(v).toolOverrides)) do
    local override = { toolObjectId = text(object(t).tool, text(object(t).toolObjectId, "")), drops = drop_lines(object(t).drops) }
    if override.toolObjectId == "" then refuse("toolObjectId cannot be blank") end
    form.overrides[i] = override
  end
  local seen = {}
  for _, o in ipairs(form.overrides) do
    if seen[o.toolObjectId] then refuse("duplicate tool override: " .. o.toolObjectId) end
    seen[o.toolObjectId] = true
  end
  return form
end

-- What an item is in a hand ---------------------------------------------------------------------------------------------------------------

local function read_tool(v)
  local t = object(v)
  local out = {
    enabled = true,
    toolClass = text(t.toolClass, ""):lower(),
    tier = t.tier ~= nil and tier(t.tier, "tool.tier") or 0,
    speedMultiplier = sb.float(number(t.speedMultiplier, 1.0)),
    materials = sb.distinct(rows(t.materials), function(m) return sb.normal_material(sb.text(m, "")) end),
    hasDurability = given(t.durability),
    durability = int(t.durability, 0),
    hasAttackDamage = given(t.attackDamage),
    attackDamage = sb.float(number(t.attackDamage, 0.0)),
  }
  if out.toolClass == "" then refuse("toolClass cannot be blank") end
  if not sb.finite(out.speedMultiplier) or out.speedMultiplier <= 0 then refuse("speedMultiplier must be > 0, got " .. sb.float_text(out.speedMultiplier)) end
  if out.hasDurability and out.durability < 1 then refuse("durability must be >= 1, got " .. out.durability) end
  if out.hasAttackDamage and not (sb.finite(out.attackDamage) and out.attackDamage >= 0) then
    refuse("attackDamage must be >= 0, got " .. sb.float_text(out.attackDamage))
  end
  return out
end

local function read_weapon(v)
  local w = object(v)
  local out = { enabled = true, group = text(w.group, ""):lower(), damageType = text(w.damageType, ""):lower(), swingSeconds = sb.float(number(w.swingSeconds, 0.0)) }
  if given(w.dice) then
    out.dice = sb.dice(sb.text(w.dice, ""))
    if not out.dice then refuse("not dice (expected e.g. 1d8+1): '" .. sb.text(w.dice, "") .. "'") end
  else
    local damage = number(w.damage, -1.0)
    if not (sb.finite(damage) and damage >= 0) then refuse("invalid flat damage " .. sb.float_text(damage)) end
    out.dice = sb.dice(sb.float_text(damage))
  end
  if out.group == "" then refuse("group cannot be blank") end
  if out.damageType == "" then refuse("damageType cannot be blank") end
  if not sb.finite(out.swingSeconds) or out.swingSeconds <= 0 then refuse("swingSeconds must be > 0, got " .. sb.float_text(out.swingSeconds)) end
  return out
end

local function vector(v)
  if not given(v) then return { 0.0, 0.0, 0.0 } end
  if type(v) ~= "table" or #v ~= 3 then refuse("a vector must be [x, y, z]") end
  for _, n in ipairs(v) do
    if type(n) ~= "number" then refuse("a vector component must be a number") end
  end
  return sb.floats(v)
end

local function read_held(v)
  if type(v) ~= "table" or is_list(v) then refuse("held must be an object") end
  if given(v.points) and (type(v.points) ~= "table" or is_list(v.points)) then refuse("held points must be an object") end
  local out = { enabled = true, points = {} }
  for i, key in ipairs(mason.names(object(v.points))) do
    local p = v.points[key]
    if not given(p) or type(p) ~= "table" or is_list(p) then refuse("held point " .. key .. " must be an object") end
    out.points[i] = { name = sb.trim(key), position = vector(p.position), rotation = vector(p.rotation) }
  end
  out.socket, out.position, out.rotation = text(v.socket, ""), vector(v.position), vector(v.rotation)
  out.scale = sb.float(number(v.scale, 1.0))
  if out.socket == "" then refuse("socket cannot be blank") end
  if not sb.finite(out.scale) or out.scale <= 0 then refuse("scale must be > 0, got " .. sb.float_text(out.scale)) end
  local seen = {}
  for _, p in ipairs(out.points) do
    if p.name == "" then refuse("point name cannot be blank") end
    if seen[p.name:lower()] then refuse("duplicate held point " .. p.name) end
    seen[p.name:lower()] = true
  end
  out.points = list(out.points)
  return out
end

-- {section, reader}, by the field an agent gives; the forms are those of the editor's sections.
local HAND = { { "tool", read_tool }, { "weapon", read_weapon }, { "held", read_held } }

-- What is told ----------------------------------------------------------------------------------------------------------------------------

local function plain(v) if given(v) then return v end end

local function record(names, values) return mason.object(names, values) end

local ANIMATION = { "clipName", "duration", "fps", "loop", "filename" }
local SOUND = { "event", "filename", "resourcePath", "volume", "pitchMin", "pitchMax", "variation" }

-- An open asset has no more to say of a clip than where it lies: name and length are read from it when the file is written.
local function open_animation(a, fps, name)
  if not given(a) then return nil end
  return record(ANIMATION, { clipName = name, duration = 0.0, fps = fps, loop = name == nil and a.loop or false, filename = a.file })
end

local function sound_rows(v)
  local out = {}
  for i, s in ipairs(rows(v)) do
    out[i] = record(SOUND, { event = s.event, filename = plain(s.file), resourcePath = plain(s.resource), volume = s.volume, pitchMin = s.pitchMin, pitchMax = s.pitchMax,
                             variation = s.variation })
  end
  return list(out)
end

local HEAD = { "version", "objectId", "objectName", "objectType", "entityType", "objectPack", "author", "description", "createdAt", "omoFilename", "textureFilename" }

local function head(now, read)
  return {
    version = read.version, objectId = now.objectId, objectName = now.objectName, objectType = now.objectType, entityType = now.entityType, objectPack = now.objectPack,
    author = now.author, description = plain(now.description), createdAt = plain(now.createdAt), omoFilename = plain(now.omoFile), textureFilename = plain(now.textureFile),
  }
end

local function with(names, more)
  local out = {}
  table.move(names, 1, #names, 1, out)
  return table.move(more, 1, #more, #out + 1, out)
end

local PROPERTIES = { "numericId", "hardness", "solid", "breakable", "atlasX", "atlasY", "renderLayer", "transparent", "flower", "stackable", "maxStackSize", "category",
                     "placeable", "material", "requiredTier" }

local function told_properties(gp, rendering)
  if not gp then return nil end
  local out = {}
  for _, name in ipairs(PROPERTIES) do out[name] = gp[name] end
  out.renderLayer, out.transparent, out.requiredTier = rendering.renderLayer, rendering.transparent, gp.requiredTier or 0
  return record(PROPERTIES, out)
end

local function told_drops(drops)
  if not drops then return nil end
  local out = { drops = drops.default, toolOverrides = {} }
  for i, o in ipairs(rows(drops.byTool)) do out.toolOverrides[i] = record({ "tool", "drops" }, { tool = o.tool, drops = o.drops }) end
  out.toolOverrides = list(out.toolOverrides)
  return record({ "drops", "toolOverrides" }, out)
end

local function describe_sbo(now, read, asset)
  local data = object(object(now.extensions)[GAMEPLAY])
  local states = {}
  for i, s in ipairs(rows(now.states)) do
    states[i] = record({ "name", "filename", "model", "animation" }, { name = s.name, filename = s.file, model = s.model, animation = open_animation(s.animation, 0.0) })
  end
  local out = head(now, read)
  out.gameProperties = told_properties(data.gameProperties, now.rendering)
  out.states = list(states)
  out.defaultStateName = plain(now.defaultState)
  out.recipeCount = #rows(object(data.recipes).assembly)
  out.smeltingRecipeCount = #rows(object(data.smeltingRecipes).recipes)
  out.fuelBurnTicks = object(data.fuel).burnTicks
  out.sounds, out.fx = sound_rows(now.sounds), plain(now.fx)
  out.drops = told_drops(data.drops)
  out.tool, out.weapon, out.held = data.tool, data.weapon, data.held
  out.rendering, out.extensions = now.rendering, list(mason.names(object(now.extensions)))
  return record(with(HEAD, { "gameProperties", "states", "defaultStateName", "recipeCount", "smeltingRecipeCount", "fuelBurnTicks", "sounds", "fx", "drops", "tool", "weapon",
                             "held", "rendering", "extensions" }), out)
end

local function describe_sbe(now, read, asset)
  local states, variants = {}, {}
  for i, s in ipairs(rows(now.states)) do
    states[i] = record({ "name", "modelOverride", "animation" }, { name = s.name, modelOverride = object(s.model).file, animation = open_animation(s.animation, 30.0, s.name) })
  end
  for i, v in ipairs(rows(now.variants)) do variants[i] = record({ "name", "modelOverride" }, { name = v.name, modelOverride = object(v.model).file }) end
  local out = head(now, read)
  out.states, out.variants, out.sounds, out.fx = list(states), list(variants), sound_rows(now.sounds), plain(now.fx)
  return record(with(HEAD, { "states", "variants", "sounds", "fx" }), out)
end

-- What a file says, as the Java tools show it: the records of the format's codec, by their names there --------------------------------------

local function file_ref(v, sum) return given(v) and record({ "filename", "checksum" }, { filename = v, checksum = sum or "" }) or nil end
local function reference(v) return given(v) and file_ref(v.file, v.checksum) or nil end

local function animation(a)
  if not given(a) then return nil end
  return record({ "filename", "checksum", "clipName", "duration", "fps", "loop", "requiredParts" }, {
    filename = a.file, checksum = a.checksum or "", clipName = plain(a.clipName), duration = sb.float(sb.double(a.duration, 0.0)), fps = sb.float(sb.double(a.fps, 30.0)),
    loop = sb.boolean(a.loop, false), requiredParts = list(rows(a.requiredParts)),
  })
end

local function sound_data(v)
  if not given(v) then return nil end
  local out = {}
  for i, s in ipairs(rows(v)) do
    out[i] = record({ "event", "filename", "checksum", "resourcePath", "volume", "pitchMin", "pitchMax", "variation", "embedded" }, {
      event = s.event, filename = plain(s.file), checksum = plain(s.checksum), resourcePath = plain(s.resource), volume = sb.float(sb.double(plain(s.volume), 1.0)),
      pitchMin = sb.float(sb.double(plain(s.pitchMin), 0.9)), pitchMax = sb.float(sb.double(plain(s.pitchMax), 1.1)), variation = sb.boolean(plain(s.variation), true),
      embedded = given(s.file),
    })
  end
  return record({ "sounds", "empty" }, { sounds = list(out), empty = #out == 0 })
end

local function fx_data(v)
  if #rows(v) == 0 then return nil end
  local out = {}
  for i, b in ipairs(v) do
    local at, params = rows(b.offset), {}
    for name, value in pairs(object(b.params)) do
      local components = sb.floats(type(value) == "table" and value or { value })
      params[name] = record({ "components", "scalar", "vector", "color" },
                            { components = components, scalar = #components == 1, vector = #components == 3, color = #components == 4 })
    end
    out[i] = record({ "event", "fx", "offsetX", "offsetY", "offsetZ", "params", "tintFromTexture" }, {
      event = b.event, fx = b.fx, offsetX = at[1] or 0.0, offsetY = at[2] or 0.0, offsetZ = at[3] or 0.0, params = record(mason.names(object(b.params)), params),
      tintFromTexture = b.tintFromTexture == true,
    })
  end
  return record({ "fx", "empty" }, { fx = list(out), empty = false })
end

local OWN = { "version", "objectId", "objectName", "objectType", "entityType", "objectPack", "checksum", "checksumAlgorithm", "author", "description", "createdAt", "omoFile",
              "textureFile", "rendering", "states", "variants", "defaultState", "sounds", "character", "meshFile", "meshChecksum", "fx", "extensions" }

-- Everything the format does not know itself: extensions, and what older files have at the top.
local function extension_data(read)
  local names, old = {}, {}
  for _, name in ipairs(mason.names(read)) do
    if not sb.contains(OWN, name) and given(read[name]) then names[#names + 1], old[name] = name, read[name] end
  end
  return record({ "extensions", "legacyFields" }, { extensions = given(read.extensions) and read.extensions or {}, legacyFields = record(names, old) })
end

local RECORD = { "version", "objectId", "objectName", "objectType", "entityType", "objectPack", "checksum", "author", "description", "createdAt", "omoFilename",
                 "textureFilename", "rendering", "states", "variants", "defaultStateName", "sounds", "fx", "extensions", "mesh", "character", "textureOnly", "modelBearing" }

local function common_record(read)
  local out = head(read, read)
  out.checksum, out.sounds, out.fx, out.extensions = read.checksum, sound_data(read.sounds), fx_data(read.fx), extension_data(read)
  return out
end

local function rendering_of(read)
  local from = object(given(read.rendering) and read.rendering or read.gameProperties)
  return record({ "renderLayer", "transparent" }, { renderLayer = text(from.renderLayer, "OPAQUE"):upper(), transparent = sb.boolean(plain(from.transparent), false) })
end

local function drop_records(v)
  local out = {}
  for i, d in ipairs(rows(v)) do
    out[i] = record({ "objectId", "minCount", "maxCount", "chance" }, { objectId = d.objectId, minCount = d.min, maxCount = d.max, chance = d.chance })
  end
  return list(out)
end

local function part_records(v)
  local out = {}
  for i, p in ipairs(rows(v)) do
    local names, when, boxes = {}, {}, {}
    for n, side in ipairs(mason.names(object(p.when))) do
      local test = p.when[side]
      local no = test:sub(1, 1) == "!"
      local word = no and test:sub(2) or test
      local tag = word:match("^tag:(.*)$")
      names[n] = side:upper()
      when[names[n]] = record({ "test", "tag", "negate" }, { test = tag and "TAG" or word:upper(), tag = tag, negate = no })
    end
    for n, b in ipairs(rows(p.boxes)) do
      boxes[n] = record({ "minX", "minY", "minZ", "maxX", "maxY", "maxZ" }, { minX = b[1], minY = b[2], minZ = b[3], maxX = b[4], maxY = b[5], maxZ = b[6] })
    end
    out[i] = record({ "state", "when", "boxes" }, { state = p.state, when = record(names, when), boxes = list(boxes) })
  end
  return list(out)
end

local function xyz(v) return record({ "x", "y", "z" }, { x = v[1], y = v[2], z = v[3] }) end

local function held_record(h)
  local names, points = mason.names(object(h.points)), {}
  for _, name in ipairs(names) do
    points[name] = record({ "position", "rotation" }, { position = xyz(h.points[name].position), rotation = xyz(h.points[name].rotation) })
  end
  return record({ "socket", "position", "rotation", "scale", "points" },
                { socket = h.socket, position = xyz(h.position), rotation = xyz(h.rotation), scale = h.scale, points = record(names, points) })
end

local function weapon_record(w)
  local count, sides, sign, bonus = w.dice:match("^(%d+)d(%d+)([+-]?)([%d.]*)$")
  local flat = tonumber(count and (bonus ~= "" and bonus or 0) or w.dice) + 0.0
  return record({ "group", "damageType", "dice", "swingSeconds" }, {
    group = w.group, damageType = w.damageType, swingSeconds = w.swingSeconds,
    dice = record({ "count", "sides", "bonus" }, { count = math.tointeger(tonumber(count or 0)), sides = math.tointeger(tonumber(sides or 1)), bonus = sign == "-" and -flat or flat }),
  })
end

-- The game data as the game reads it, wherever the file has it.
local function gameplay_record(read, now)
  local data = object(object(now.extensions)[GAMEPLAY])
  local raw = object(object(object(read.extensions)[GAMEPLAY]).gameProperties or read.gameProperties)
  local out = { fuel = data.fuel, tool = data.tool, fuelTable = data.fuelTable }
  if data.gameProperties then
    local names = with(PROPERTIES, { "facing" })
    out.gameProperties = {}
    for _, name in ipairs(names) do out.gameProperties[name] = data.gameProperties[name] end
    out.gameProperties.requiredTier = data.gameProperties.requiredTier or 0
    out.gameProperties.facing = data.gameProperties.facing or false
    out.gameProperties.category = given(raw.category) and out.gameProperties.category or nil
    record(names, out.gameProperties)
  end
  if data.recipes then
    local recipes = {}
    for i, r in ipairs(data.recipes.assembly) do
      recipes[i] = record({ "ingredients", "outputCount", "alwaysSucceeds" }, { ingredients = r.ingredients, outputCount = r.outputCount, alwaysSucceeds = r.alwaysSucceeds or false })
    end
    out.recipes = { assembly = list(recipes) }
  end
  if data.smeltingRecipes then
    local recipes = {}
    for i, r in ipairs(data.smeltingRecipes.recipes) do recipes[i] = record({ "inputObjectId", "outputCount" }, { inputObjectId = r.input, outputCount = r.outputCount }) end
    out.smeltingRecipes = { recipes = list(recipes) }
  end
  if data.drops then
    local overrides, empty = {}, #data.drops.default == 0
    for i, o in ipairs(rows(data.drops.byTool)) do
      overrides[i] = record({ "toolObjectId", "drops" }, { toolObjectId = o.tool, drops = drop_records(o.drops) })
      empty = empty and #overrides[i].drops == 0
    end
    out.drops = record({ "drops", "toolOverrides", "empty" }, { drops = drop_records(data.drops.default), toolOverrides = list(overrides), empty = empty })
  end
  out.weapon = data.weapon and weapon_record(data.weapon)
  out.held = data.held and held_record(data.held)
  out.multipart = data.multipart and { parts = part_records(data.multipart) }
  out.empty = next(data) == nil
  out.dictionaries, out.connectTags = data.dictionaries or list {}, data.connectTags or list {}
  return record({ "gameProperties", "recipes", "smeltingRecipes", "fuel", "drops", "tool", "weapon", "dictionaries", "fuelTable", "connectTags", "multipart", "held", "empty" }, out)
end

-- What is written -------------------------------------------------------------------------------------------------------------------------

local function rendering_field(form) return record({ "renderLayer", "transparent" }, { renderLayer = form.layer, transparent = form.transparent }) end

mason.agent("sbo", {
  describe = describe_sbo,

  manifest = function(read, now, asset)
    local out, states = common_record(read), {}
    for i, s in ipairs(rows(read.states)) do
      states[i] = record({ "name", "filename", "model", "checksum", "animation", "mesh" }, {
        name = s.name, filename = s.file, model = sb.boolean(s.model, false), checksum = s.checksum or "", animation = animation(s.animation), mesh = file_ref(s.meshFile, s.meshChecksum),
      })
    end
    out.rendering, out.states, out.defaultStateName = rendering_of(read), list(states), #states > 0 and plain(read.defaultState) or nil
    out.mesh = file_ref(read.meshFile, read.meshChecksum)
    out.textureOnly, out.modelBearing = not asset.model, asset.model
    return record(RECORD, out), { gameplay = gameplay_record(read, now) }
  end,

  patch = function(patch, forms, asset)
    patch.defaultState, patch.defaultStateName = patch.defaultStateName, nil
    local form, rendering = forms["stonebreak.sbo.game-properties"], forms["stonebreak.sbo.rendering"]
    if patch.gameProperties == null then
      form.hasGameProperties = false
    elseif patch.gameProperties ~= nil then
      local g = object(patch.gameProperties)
      if not form.hasGameProperties then
        local new = usual_properties(asset.type == "block", false, -1, g)
        for name, value in pairs(new) do form[name] = value end
        form.hasGameProperties = true
      end
      take_properties(form, g)
      take_rendering(rendering, g)
    end
    take_rendering(rendering, object(patch.rendering))
    if not sb.contains({ "OPAQUE", "CUTOUT", "TRANSLUCENT" }, rendering.layer) then rendering.layer = "OPAQUE" end
    if patch.fuel ~= nil then
      form.isFuel = given(patch.fuel)
      if form.isFuel then form.fuelBurnTicks = math.max(1, type(patch.fuel) == "number" and sb.integer(patch.fuel) or int(object(patch.fuel).burnTicks, 1600)) end
    end
    if patch.drops ~= nil then forms["stonebreak.sbo.drops"] = drops_form(patch.drops) end
    for _, h in ipairs(HAND) do
      local field, read = h[1], h[2]
      if given(patch[field]) then
        forms["stonebreak.sbo." .. field] = within(field, read, patch[field])
      elseif patch[field] ~= nil then
        forms["stonebreak.sbo." .. field].enabled = false
      end
    end
  end,

  export = function(params, asset)
    local out, data = {}, {}
    local block, sprite = asset.type == "block", not asset.model
    local numbers = mason.objects.number(asset.type)
    if given(params.gameProperties) or given(params.numericId) or numbers then
      local g = object(params.gameProperties)
      local numericId = int(params.numericId, int(g.numericId, numbers and numbers.next or -1))
      local form = take_properties(usual_properties(block, sprite, numericId, g), g)
      form.numericId = numericId
      if block and numericId <= 0 then refuse("invalid_params: numericId must be > 0 for blocks") end
      if sprite and asset.type == "item" and numericId <= 0 then refuse("invalid_params: numericId must be > 0 for texture items (ItemRegistry keys on it)") end
      sb.write_properties(data, form)
      local rendering = { layer = sprite and "CUTOUT" or "OPAQUE", transparent = sprite }
      take_rendering(rendering, g)
      out.rendering = rendering_field(rendering)
    end
    if params.drops ~= nil then sb.write_drops(drops_form(params.drops), data) end
    for _, h in ipairs(HAND) do
      local field, read = h[1], h[2]
      if given(params[field]) then sb["write_" .. field](within(field, read, params[field]), data) end
    end
    if next(data) then out.extensions = { [GAMEPLAY] = data } end
    return out
  end,
})

-- One nobody knows is "other".
local function entity_type(v)
  local id = sb.trim(sb.text(v, "")):lower()
  return sb.contains(sb.ENTITIES, id) and id or "other"
end

mason.agent("sbe", {
  describe = describe_sbe,

  manifest = function(read, now, asset)
    local out, states, variants = common_record(read), {}, {}
    for i, s in ipairs(rows(read.states)) do
      states[i] = record({ "name", "modelOverride", "animation" }, { name = s.name, modelOverride = reference(s.model), animation = animation(s.animation) })
    end
    for i, v in ipairs(rows(read.variants)) do variants[i] = record({ "name", "modelOverride" }, { name = v.name, modelOverride = reference(v.model) }) end
    out.entityType = out.entityType or "other"
    out.states, out.variants, out.character = list(states), list(variants), reference(read.character)
    return record(RECORD, out)
  end,

  patch = function(patch, forms, asset)
    if given(patch.entityType) then forms["stonebreak.sbe.entity-type"].id = entity_type(patch.entityType) end
  end,

  export = function(params, asset) return { entityType = given(params.entityType) and entity_type(text(params.entityType, "mob")) or "mob" } end,
})
