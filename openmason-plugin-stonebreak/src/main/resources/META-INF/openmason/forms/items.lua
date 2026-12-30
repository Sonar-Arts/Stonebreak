-- "Tool", "Weapon" and "Held": what an item is in a hand.
local sb = stonebreak

local function check_box(ui, label, form, field)
  local on = ui.checkbox(label, form[field])
  if on ~= nil then
    form[field] = on
    ui.edit()
  end
end

local function preset(ui, form, field, id, hint, label, presets)
  local text = sb.preset_field(ui, id, hint, form[field], label, presets)
  if text then
    form[field] = text
    ui.edit()
  end
end

-- A number that is never below `least`.
local function number(ui, form, field, label, step, fast, format, least)
  ui.width(sb.INPUT)
  local n = ui.number(label, form[field], step, fast, format)
  if n then
    form[field] = n < least and least or n
    ui.edit()
  end
end

local function int(ui, form, field, label, least)
  ui.width(sb.INPUT)
  local n = ui.int(label, form[field])
  if n then
    form[field] = math.max(least, n)
    ui.edit()
  end
end

-- Tool ------------------------------------------------------------------------------------------------------------------------------------

local function draw_materials(ui, form, asset)
  local session = sb.session("tool", asset)
  local known = sb.mining().materials
  if #form.materials == 0 then ui.dim("No materials yet; this tool speeds nothing up.") end
  for i, material in ipairs(form.materials) do
    if ui.small_button("x##tool_mat_rm" .. i) then
      table.remove(form.materials, i)
      ui.edit()
      break
    end
    ui.same_line()
    ui.text(material)
    if not sb.contains(known, material) then
      ui.same_line()
      ui.tone("warning", "(no block uses this material)")
    end
  end
  ui.gap(4)
  local function add(material)
    form.materials[#form.materials + 1] = material
    ui.edit()
  end
  ui.width(sb.NAME)
  ui.combo("##tool_mat_add", "Add material...", function()
    for _, material in ipairs(known) do
      if not sb.contains(form.materials, material) and ui.selectable(material) then add(material) end
    end
  end)
  ui.same_line()
  ui.width(sb.NAME)
  session.typed = ui.input("##tool_mat_custom", session.typed or "", "new material") or session.typed
  ui.same_line()
  if ui.button("Add##tool_mat_custom_add") then
    local material = sb.normal_material(session.typed)
    if material and not sb.contains(form.materials, material) then add(material) end
    session.typed = ""
  end
  ui.same_line()
  if ui.small_button("Rescan##tool_mat_rescan") and mason.objects.refresh then mason.objects.refresh() end
  if ui.hovered() then ui.help("Re-read every SBO on disk for block materials and tools") end
end

local NO_MATERIALS = "Tool: add at least one material it is effective on"

local function check_tool(form)
  if not form.enabled then return nil end
  if sb.blank(form.toolClass) then return "Tool: a tool class is required (e.g. pickaxe)" end
  if not (form.speedMultiplier > 0) then return "Tool: speed multiplier must be greater than 0" end
  if #form.materials == 0 then return NO_MATERIALS end
end

function sb.write_tool(form, all)
  local problem = check_tool(form)
  if problem and problem ~= NO_MATERIALS then return end  -- that alone can be shown, though not saved
  all.tool = form.enabled and sb.record(sb.TOOL, {
    toolClass = sb.trim(form.toolClass):lower(),
    tier = math.max(0, form.tier),
    speedMultiplier = sb.float(form.speedMultiplier),
    materials = sb.distinct(form.materials, sb.normal_material),
    durability = form.hasDurability and math.max(1, form.durability) or nil,
    attackDamage = form.hasAttackDamage and sb.float(math.max(0.0, form.attackDamage)) or nil,
  }, all.tool) or nil
end

mason.form("tool", {
  load = function(all, asset)
    local t = sb.read_tool(all.tool)
    return {
      enabled = t ~= nil,
      toolClass = t and t.toolClass or "",
      tier = t and t.tier or 0,
      speedMultiplier = t and t.speedMultiplier or 0.5,
      materials = t and t.materials or mason.list {},
      hasDurability = t ~= nil and t.durability ~= nil,
      durability = t and t.durability or 64,
      hasAttackDamage = t ~= nil and t.attackDamage ~= nil,
      attackDamage = t and t.attackDamage or 1.0,
    }
  end,

  draw = function(ui, form, asset)
    sb.item_only(ui, asset, "Tool")
    ui.dim("A mining tool breaks blocks of the listed materials faster.")
    check_box(ui, "This item is a mining tool", form, "enabled")
    if not form.enabled then return end

    ui.heading("Kind")
    preset(ui, form, "toolClass", "##tool_class", "e.g. pickaxe", "Tool Class", { "pickaxe", "axe", "shovel", "hoe" })

    ui.heading("Strength")
    int(ui, form, "tier", "Tier", 0)
    ui.same_line()
    ui.dim("(" .. sb.tier_name(form.tier) .. ")")
    number(ui, form, "speedMultiplier", "Speed Multiplier", 0.05, 0.1, "%.2f", 0.01)
    local factor = form.speedMultiplier
    if factor >= 1 then
      ui.tone("warning", "  A multiplier of 1 or more gives no speed-up.")
    else
      ui.dim("Block hardness x " .. sb.fixed(factor, 2) .. ": " .. sb.fixed(sb.f32(1 / factor), 1) .. "x faster than by hand (floored at "
             .. sb.fixed(sb.LEAST_HARDNESS, 1) .. " s).")
    end

    ui.heading("Effective On")
    draw_materials(ui, form, asset)

    ui.heading("Optional Stats")
    ui.dim("Stored in the SBO for future systems; the game does not read them yet.")
    check_box(ui, "Durability##tool_dur", form, "hasDurability")
    if form.hasDurability then
      ui.same_line(160)
      int(ui, form, "durability", "uses##tool_dur_val", 1)
    end
    check_box(ui, "Attack Damage##tool_atk", form, "hasAttackDamage")
    if form.hasAttackDamage then
      ui.same_line(160)
      number(ui, form, "attackDamage", "damage##tool_atk_val", 0.5, 1, "%.1f", 0.0)
    end
  end,

  check = check_tool,

  write = sb.write_tool,
})

-- Weapon ----------------------------------------------------------------------------------------------------------------------------------

-- "2d4+1", "1d8", "3": as the game writes it (DamageDice), or nil.
function sb.dice(text)
  local s = sb.trim(text or ""):lower()
  local count, sides, bonus = s:match("^(%d%d?%d?)d(%d%d?%d?%d?)%s*(.-)$")
  if not count then bonus = s end
  if bonus == "" and not count then return nil end
  if bonus ~= "" then
    local sign, digits = bonus:match("^([+-]?)%s*(%d+)$")
    if not digits then sign, digits = bonus:match("^([+-]?)%s*(%d+%.%d+)$") end
    if not digits or (count and sign == "") then return nil end
    bonus = sb.float((tonumber(digits) + 0.0) * (sign == "-" and -1 or 1))
  else
    bonus = 0.0
  end
  count, sides = math.tointeger(tonumber(count or 0)), math.tointeger(tonumber(sides or 1))
  if not sb.finite(bonus) or (count > 0 and sides < 1) or (count == 0 and bonus < 0) then return nil end
  local function plain(n) return n == math.floor(n) and string.format("%d", n) or sb.float_text(n) end
  if count == 0 then return plain(bonus) end
  local out = count .. "d" .. sides
  return bonus == 0 and out or out .. (bonus > 0 and "+" or "-") .. plain(math.abs(bonus))
end

local WEAPON = { "group", "damageType", "dice", "swingSeconds" }

local function read_weapon(w)
  if type(w) ~= "table" then return nil end
  local out = {
    group = sb.trim(sb.text(w.group, "")):lower(),
    damageType = sb.trim(sb.text(w.damageType, "")):lower(),
    -- Older files have a plain number.
    dice = sb.dice(w.dice ~= nil and sb.text(w.dice) or sb.float_text(sb.double(w.damage, -1.0))),
    swingSeconds = sb.float(sb.double(w.swingSeconds, 0.0)),
  }
  if out.group == "" or out.damageType == "" or not out.dice or not sb.finite(out.swingSeconds) or out.swingSeconds <= 0 then return nil end
  return out
end

local function check_weapon(form)
  if not form.enabled then return nil end
  if sb.blank(form.group) then return "Weapon: a weapon group is required (e.g. one_handed)" end
  if sb.blank(form.damageType) then return "Weapon: a damage type is required (e.g. slashing)" end
  if not sb.dice(form.dice) then return "Weapon: damage dice must look like 1d8 or 1d8+1" end
  if not (form.swingSeconds > 0) then return "Weapon: swing time must be greater than 0" end
end

function sb.write_weapon(form, all)
  if check_weapon(form) then return end
  if not form.enabled then
    all.weapon = nil
    return
  end
  all.weapon = sb.record(WEAPON, {
    group = sb.trim(form.group):lower(),
    damageType = sb.trim(form.damageType):lower(),
    dice = sb.dice(form.dice),
    swingSeconds = sb.float(form.swingSeconds),
  }, all.weapon)
  all.weapon.damage = nil
end

mason.form("weapon", {
  load = function(all, asset)
    local w = read_weapon(all.weapon)
    return {
      enabled = w ~= nil,
      group = w and w.group or "",
      damageType = w and w.damageType or "",
      dice = w and w.dice or "1d6",
      swingSeconds = w and w.swingSeconds or 0.5,
    }
  end,

  draw = function(ui, form, asset)
    sb.item_only(ui, asset, "Weapon")
    ui.dim("A weapon's group picks the wielder's proficiency; its damage type meets resistances.")
    check_box(ui, "This item is a weapon", form, "enabled")
    if not form.enabled then return end

    ui.heading("Kind")
    preset(ui, form, "group", "##weapon_group", "e.g. one_handed", "Group", { "unarmed", "one_handed", "two_handed", "ranged" })
    preset(ui, form, "damageType", "##weapon_damage_type", "e.g. slashing", "Damage Type", { "slashing", "piercing", "blunt", "fire", "arcane" })

    ui.heading("Strength")
    ui.width(sb.INPUT)
    local text = ui.input("Damage Dice", form.dice, "e.g. 1d8+1")
    if text then
      form.dice = text
      ui.edit()
    end
    number(ui, form, "swingSeconds", "Swing Seconds", 0.05, 0.1, "%.2f", 0.05)
    ui.dim("Dice rolled per hit, plus a flat bonus; a critical hit doubles the dice.")
    ui.dim("Seconds between hits for a Trained wielder; other ranks scale it.")
  end,

  check = check_weapon,

  write = sb.write_weapon,
})

-- Held ------------------------------------------------------------------------------------------------------------------------------------

local HELD, POINT = { "socket", "position", "rotation", "scale", "points" }, { "position", "rotation" }

-- {x, y, z}; zero when it is not there, nil when it is something else.
local function vector(v)
  if v == nil then return { 0.0, 0.0, 0.0 } end
  if type(v) ~= "table" or #v ~= 3 then return nil end
  for _, n in ipairs(v) do
    if type(n) ~= "number" or not sb.finite(sb.f32(n)) then return nil end
  end
  return sb.floats(v)
end

local function names_of(t)
  if mason.names then return mason.names(t) end
  local out = {}
  for name in pairs(t) do out[#out + 1] = name end
  table.sort(out)
  return out
end

local function read_held(h)
  if type(h) ~= "table" then return nil end
  local out = {
    socket = sb.trim(sb.text(h.socket, "")),
    position = vector(h.position),
    rotation = vector(h.rotation),
    scale = sb.float(sb.double(h.scale, 1.0)),
    points = {},
  }
  if out.socket == "" or not out.position or not out.rotation or not sb.finite(out.scale) or out.scale <= 0 then return nil end
  if h.points ~= nil and type(h.points) ~= "table" then return nil end
  local seen = {}
  for _, key in ipairs(names_of(h.points or {})) do
    local p, name = h.points[key], sb.trim(tostring(key))
    if type(p) ~= "table" or name == "" or seen[name:lower()] then return nil end
    seen[name:lower()] = true
    local position, rotation = vector(p.position), vector(p.rotation)
    if not position or not rotation then return nil end
    out.points[#out.points + 1] = { name = name, position = position, rotation = rotation, kept = sb.kept(p, POINT) }
  end
  return out
end

local function all_finite(v) return sb.finite(v[1]) and sb.finite(v[2]) and sb.finite(v[3]) end

local function check_held(form)
  if not form.enabled then return nil end
  if sb.blank(form.socket) then return "Held: a socket is required (e.g. grip_r)" end
  if not (form.scale > 0) then return "Held: scale must be greater than 0" end
  if not all_finite(form.position) then return "Held: position must be finite" end
  if not all_finite(form.rotation) then return "Held: rotation must be finite" end
  local seen = {}
  for _, p in ipairs(form.points) do
    local name = sb.trim(p.name)
    if name == "" then return "Held: every point needs a name" end
    if seen[name:lower()] then return "Held: duplicate point " .. name end
    seen[name:lower()] = true
    if not all_finite(p.position) then return "Held: point " .. name .. " position must be finite" end
    if not all_finite(p.rotation) then return "Held: point " .. name .. " rotation must be finite" end
  end
end

local function draw_vector(ui, form, field, label, format)
  local v = ui.number3(label, form[field], format)
  if v then
    form[field] = v
    ui.edit()
  end
end

function sb.write_held(form, all)
  if check_held(form) then return end
  if not form.enabled then
    all.held = nil
    return
  end
  local names, points = {}, {}
  for i, p in ipairs(form.points) do
    names[i] = sb.trim(p.name)
    points[names[i]] = sb.record(POINT, { position = sb.floats(p.position), rotation = sb.floats(p.rotation) }, sb.copy(p.kept))
  end
  all.held = sb.record(HELD, {
    socket = sb.trim(form.socket),
    position = sb.floats(form.position),
    rotation = sb.floats(form.rotation),
    scale = sb.float(form.scale),
    points = #names > 0 and sb.record(names, points) or nil,
  }, all.held)
end

mason.form("held", {
  load = function(all, asset)
    local h = read_held(all.held)
    return {
      enabled = h ~= nil,
      socket = h and h.socket or "grip_r",
      position = h and h.position or { 0.0, 0.0, 0.0 },
      rotation = h and h.rotation or { 0.0, 0.0, 0.0 },
      scale = h and h.scale or 1.0,
      points = mason.list(h and h.points or {}),
    }
  end,

  draw = function(ui, form, asset)
    ui.dim("How the object sits in a character's hand. Off = the default grip of its kind.")
    check_box(ui, "Override the held grip", form, "enabled")
    if not form.enabled then return end

    ui.heading("Socket")
    preset(ui, form, "socket", "##held_socket", "e.g. grip_r", "Socket", { "grip_r", "grip_l", "back", "head" })
    ui.dim("grip_r = main hand, grip_l = off hand (a bow).")

    ui.heading("Grip (socket space)")
    draw_vector(ui, form, "position", "Position##held_pos", "%.3f")
    draw_vector(ui, form, "rotation", "Rotation##held_rot", "%.1f")
    number(ui, form, "scale", "Scale##held_scale", 0.05, 0.1, "%.2f", 0.01)
    ui.dim("Position in blocks, rotation in degrees (X, Y, Z order). The character faces -Z;")
    ui.dim("at rest the grip sockets carry the model axes (right hand outside = +X).")

    ui.heading("Points (object space)")
    ui.dim("Named points of the object in its held frame: flame (torch light), tip (rod line),")
    ui.dim("head (staff bolts), grip_2 (second hand). A sprite without a tip gets its top voxel.")
    local gone
    for i, p in ipairs(form.points) do
      ui.scope("held_point_" .. i, function()
        ui.width(sb.NAME)
        local name = ui.input("##name", p.name, "name")
        if name then
          p.name = name
          ui.edit()
        end
        ui.same_line()
        if ui.small_button("Remove") then gone = i end
        draw_vector(ui, p, "position", "Position##pos", "%.4f")
        draw_vector(ui, p, "rotation", "Rotation##rot", "%.1f")
      end)
    end
    if gone then
      table.remove(form.points, gone)
      ui.edit()
    end
    ui.width(sb.COMBO)
    ui.combo("##add_point", "Add point", function()
      for _, name in ipairs { "tip", "flame", "head", "grip_2" } do
        if ui.selectable(name) then
          form.points[#form.points + 1] = { name = name, position = { 0.0, 0.0, 0.0 }, rotation = { 0.0, 0.0, 0.0 } }
          ui.edit()
        end
      end
    end)
  end,

  check = check_held,

  write = sb.write_held,
})
