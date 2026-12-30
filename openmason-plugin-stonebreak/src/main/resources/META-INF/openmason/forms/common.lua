-- What the forms share. They say about a manifest's sections what the game's SboGameplayCodec reads and writes: the same fields in the same
-- order, the same left out, numbers as a Java float prints them. A section the game would not read is not there; fields the game does not
-- know stay (in `kept` of a row, or because an object is changed where it is).

stonebreak = {}
local sb = stonebreak

sb.INPUT = 140   -- numbers
sb.NAME = 160    -- names
sb.COMBO = 120   -- lists of presets
sb.TILE = 40     -- a picture of an object

-- Values as Jackson reads them ------------------------------------------------------------------------------------------------------------

function sb.trim(s) return (s:gsub("^%s+", ""):gsub("%s+$", "")) end
function sb.blank(s) return s == nil or s:find("%S") == nil end

function sb.table(v) return type(v) == "table" and v or nil end

function sb.text(v, default)
  if v == nil then return default end
  if type(v) == "table" then return "" end
  return tostring(v)
end

function sb.boolean(v, default)
  if v == nil then return default end
  if type(v) == "number" then return v ~= 0 end
  return v == true or v == "true"
end

local WORDS = { Infinity = math.huge, INF = math.huge, ["-Infinity"] = -math.huge, ["-INF"] = -math.huge }

function sb.double(v, default)
  if v == nil then return default end
  if type(v) == "boolean" then return v and 1.0 or 0.0 end
  if type(v) == "string" then return WORDS[sb.trim(v)] or tonumber(v) or 0.0 end
  return type(v) == "number" and v + 0.0 or 0.0
end

function sb.integer(v, default)
  if v == nil then return default end
  local n = sb.double(v, 0.0)
  if n ~= n then return 0 end
  n = math.max(-2147483648, math.min(2147483647, n))
  return math.tointeger(n >= 0 and math.floor(n) or math.ceil(n))
end

-- The float nearest to x.
function sb.f32(x)
  if x ~= x or x == math.huge or x == -math.huge then return x end
  return (string.unpack("<f", string.pack("<f", x)))
end

-- That float with no more digits than tell it from the next: 0.1, where the float is 0.10000000149.
function sb.float(x)
  local f = sb.f32(x)
  if f ~= f or f == math.huge or f == -math.huge or f == 0 then return f + 0.0 end
  for digits = 1, 9 do
    local short = tonumber(string.format("%." .. digits .. "g", f)) + 0.0
    if sb.f32(short) == f then return short end
  end
  return f
end

function sb.floats(list)
  local out = {}
  for i, v in ipairs(list) do out[i] = sb.float(v) end
  return out
end

function sb.finite(x) return x == x and x ~= math.huge and x ~= -math.huge end

-- As Java puts a float into a text: "1.0", "0.25", "1.0E10".
function sb.float_text(x)
  local f = sb.float(x)
  if f ~= f then return "NaN" end
  if not sb.finite(f) then return f > 0 and "Infinity" or "-Infinity" end
  local size = math.abs(f)
  local plain = size == 0 or (size >= 1e-3 and size < 1e7)
  for digits = 1, 12 do
    local s = string.format("%." .. digits .. (plain and "f" or "e"), f)
    if tonumber(s) == f then return (s:gsub("e([+-])0*", function(sign) return "E" .. (sign == "-" and sign or "") end)) end
  end
  return tostring(f)
end

-- Java rounds a half up where C looks at the bits behind it.
function sb.fixed(x, decimals) return string.format("%." .. decimals .. "f", x * (1 + 1e-15)) end

-- Objects and lists -----------------------------------------------------------------------------------------------------------------------

-- `values` as an object whose fields stand in the order of `names`. old: the object it takes the place of; what is not among the names stays
-- in it, and a name without a value goes.
function sb.record(names, values, old)
  local out = sb.table(old) or {}
  for _, name in ipairs(names) do out[name] = values[name] end
  return mason.object and mason.object(names, out) or out
end

function sb.copy(t)
  if type(t) ~= "table" then return t end
  local out = setmetatable({}, getmetatable(t))
  for k, v in pairs(t) do out[k] = v end
  return out
end

function sb.deep(t)
  if type(t) ~= "table" then return t end
  local out = setmetatable({}, getmetatable(t))
  for k, v in pairs(t) do out[k] = sb.deep(v) end
  return out
end

-- The fields of t that are not among the names; nil when there are none.
function sb.kept(t, names)
  local known, out = {}, nil
  for _, name in ipairs(names) do known[name] = true end
  for k, v in pairs(t) do
    if not known[k] then
      out = out or {}
      out[k] = v
    end
  end
  return out
end

function sb.contains(list, value)
  for _, v in ipairs(list) do
    if v == value then return true end
  end
  return false
end

-- Without blank ones and without a second one of the same; `clean` makes one of what is written, or nil.
function sb.distinct(list, clean)
  local out = {}
  for _, v in ipairs(sb.table(list) or {}) do
    local word = clean(v)
    if word and not sb.contains(out, word) then out[#out + 1] = word end
  end
  return mason.list(out)
end

-- What is not the document's (a chosen row, a half written name), for as long as a file is open.
local sessions = {}
function sb.session(form, asset, fresh)
  local key = form .. "/" .. tostring(asset.opened) .. (asset.exporting and "/export" or "")
  if not sessions[key] then sessions[key] = fresh or {} end
  return sessions[key]
end

-- Names -----------------------------------------------------------------------------------------------------------------------------------

-- "ns:oak_log" -> "oak_log".
function sb.local_name(id)
  local colon = id:find(":", 1, true)
  return colon and id:sub(colon + 1) or id
end

-- "ns:clay_chunk" -> "Clay Chunk".
function sb.display_name(id)
  local spaced = sb.local_name(id):gsub("[_-]", " ")
  return (spaced:gsub("^%l", string.upper):gsub(" %l", string.upper))
end

-- Item dictionaries: a recipe that names "#id" takes any object that is in the dictionary.
function sb.is_dictionary(ref) return ref ~= nil and ref:find("^%s*#") ~= nil end
function sb.strip_dictionary(ref) return sb.trim((sb.trim(ref or ""):gsub("^#", ""))) end
function sb.dictionary(id) return "#" .. sb.strip_dictionary(id) end

-- The name of an object without its namespace; a dictionary keeps its sign.
function sb.short_label(ref)
  local name = sb.local_name(ref)
  return sb.is_dictionary(ref) and name:sub(1, 1) ~= "#" and "#" .. name or name
end

function sb.normal_material(name)
  local s = sb.trim(name or ""):lower()
  return s ~= "" and s or nil
end

-- Mining (ToolMiningRules) ----------------------------------------------------------------------------------------------------------------

sb.TIERS = { "wood", "stone", "iron", "diamond" }
sb.LEAST_HARDNESS = 0.1

function sb.tier_name(tier) return sb.TIERS[tier + 1] or tostring(tier) end

-- A number or the name of one.
function sb.tier(v)
  if v == nil then return 0 end
  if type(v) == "number" then return sb.integer(v) end
  local name = sb.trim(sb.text(v, "")):lower()
  if name == "wooden" then name = "wood" end
  for i, known in ipairs(sb.TIERS) do
    if known == name then return i - 1 end
  end
  local n = name:find("^[+-]?%d+$") and math.tointeger(tonumber((name:gsub("^%+", "")))) or -1
  return n >= 0 and n or 0
end

function sb.works_on(tool, material, tier) return material ~= nil and tool.tier >= tier and sb.contains(tool.materials, material) end

-- Seconds to break a block with a tool.
function sb.break_seconds(tool, material, tier, hardness)
  local factor = sb.works_on(tool, material, tier) and tool.speedMultiplier or 1.0
  if factor >= 1 then return hardness end
  return math.max(sb.LEAST_HARDNESS, sb.f32(sb.f32(hardness) * sb.f32(factor)))
end

local TOOL = { "toolClass", "tier", "speedMultiplier", "materials", "durability", "attackDamage" }
sb.TOOL = TOOL

-- What the game makes of a `tool` section; nil when that is nothing.
function sb.read_tool(t)
  if type(t) ~= "table" then return nil end
  local out = {
    toolClass = sb.trim(sb.text(t.toolClass, "")):lower(),
    tier = sb.tier(t.tier),
    speedMultiplier = sb.float(sb.double(t.speedMultiplier, 1.0)),
    materials = sb.distinct(t.materials, function(m) return sb.normal_material(sb.text(m, "")) end),
    durability = sb.integer(t.durability),
    attackDamage = t.attackDamage ~= nil and sb.float(sb.double(t.attackDamage)) or nil,
  }
  if out.toolClass == "" or out.tier < 0 or not sb.finite(out.speedMultiplier) or out.speedMultiplier <= 0 then return nil end
  if out.durability and out.durability < 1 then return nil end
  if out.attackDamage and not (sb.finite(out.attackDamage) and out.attackDamage >= 0) then return nil end
  return out
end

-- Where a field of the sections is: at the top in older files.
function sb.pointers(field) return { "/extensions/stonebreak:gameplay/" .. field, "/" .. field } end

-- What one asks of all objects of the game, until one of them changes.
function sb.remembered(make)
  local revision, value
  return function()
    local now = mason.objects.revision()
    if value == nil or now ~= revision then revision, value = now, make() end
    return value
  end
end

-- The mining tools there are ({name, tool}), and all materials of blocks and tools.
sb.mining = sb.remembered(function()
  local materials, seen, tools = {}, {}, {}
  local function add(material)
    if material and not seen[material] then
      seen[material] = true
      materials[#materials + 1] = material
    end
  end
  for _, o in ipairs(mason.objects.values(sb.pointers("gameProperties"))) do
    if o.file == "sbo" and type(o.value) == "table" then add(sb.normal_material(sb.text(o.value.material))) end
  end
  for _, o in ipairs(mason.objects.values(sb.pointers("tool"))) do
    local tool = o.file == "sbo" and sb.read_tool(o.value)
    if tool then
      tools[#tools + 1] = { id = o.id, name = o.name, tool = tool }
      for _, material in ipairs(tool.materials) do add(material) end
    end
  end
  table.sort(materials)
  table.sort(tools, function(a, b)
    if a.tool.toolClass ~= b.tool.toolClass then return a.tool.toolClass < b.tool.toolClass end
    if a.tool.tier ~= b.tool.tier then return a.tool.tier < b.tool.tier end
    return a.id < b.id
  end)
  return { materials = materials, tools = tools }
end)

-- Controls --------------------------------------------------------------------------------------------------------------------------------

-- A name beside a list of usual ones. The new name, or nil.
function sb.preset_field(ui, id, hint, value, label, presets)
  ui.width(sb.NAME)
  local out = ui.input(id, value, hint)
  ui.same_line()
  ui.width(sb.COMBO)
  ui.combo(label, "Presets", function()
    for _, preset in ipairs(presets) do
      if ui.selectable(preset, preset == sb.trim(value)) then out = preset end
    end
  end)
  return out
end

-- A field whose text is taken with Enter or by the button behind it; until then it is the session's. The text when it is taken.
function sb.adding_field(ui, id, hint, session, button)
  ui.width(sb.NAME)
  local typed, entered = ui.input(id, session.typed or "", hint, true)
  if typed then session.typed = typed end
  ui.same_line()
  if not (ui.small_button(button) or entered) then return nil end
  local text = session.typed or ""
  session.typed = ""
  return text
end

function sb.item_only(ui, asset, what)
  if asset.type ~= "item" then
    ui.tone("warning", what .. " data is read from item SBOs only. Set Object Type to \"item\" on the Metadata tab.")
    ui.gap(4)
  end
end

-- "ID 36 taken by stonebreak:furnace" below a number that another object has.
function sb.number_hint(ui, asset, number)
  if number < 0 or not mason.objects.number(asset.type) then return end
  local holder = mason.objects.holder(asset.type, number, asset.id)
  if holder then ui.error("ID " .. number .. " taken by " .. holder.object) end
end

-- The [-] and [+] of a count.
function sb.paint_step(glyph, enabled)
  return function(g, x, y, w, h, s)
    local hover, press = enabled and s.hover or 0, enabled and s.press or 0
    if hover > 0.02 then g.round(x + 2, y + 3, w - 4, h - 6, (h - 6) / 2, g.alpha(g.theme.hover, hover)) end
    local color = enabled and g.mix(g.theme.dim, g.theme.text, math.max(hover, press)) or g.theme.faint
    g.text(glyph, x + w / 2, y + h / 2, "center", "medium", 13, color)
  end
end
