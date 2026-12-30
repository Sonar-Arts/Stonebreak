-- "Neighbour Shapes": which states of a block are drawn, by what is beside it. Each part is a state, what every side has to be, and the boxes one
-- runs against while it is drawn.
local sb = stonebreak

local SIDES = { "up", "down", "north", "south", "east", "west", "northeast", "northwest", "southeast", "southwest" }
-- What a side can be asked; the number of a choice is its place here, from 0.
local CHOICES = { "Any", "Full cube", "Not full cube", "Same block", "Not same block", "Tag", "Not tag" }
local TAG = 5
local MOST_TESTS = 12
local MOST = { x = 1.0, y = 1.5, z = 1.0 }
local PART = { "state", "when", "boxes" }

local COLUMNS = { "State" }
for _, side in ipairs(SIDES) do COLUMNS[#COLUMNS + 1] = side end
COLUMNS[#COLUMNS + 1] = "Boxes"
COLUMNS[#COLUMNS + 1] = ""

-- "!tag:stonebreak:fence" -> {choice, tag}; nil when it is nothing the game knows.
local function read_test(v)
  local text = sb.trim(sb.text(v, "null"))
  local no = text:sub(1, 1) == "!" and 1 or 0
  if no == 1 then text = sb.trim(text:sub(2)) end
  local word = text:lower()
  if word == "full_cube" then return { choice = 1 + no, tag = "" } end
  if word == "same" then return { choice = 3 + no, tag = "" } end
  if word:sub(1, 4) == "tag:" then
    local tag = sb.trim(text:sub(5))
    return tag ~= "" and { choice = TAG + no, tag = tag } or nil
  end
end

local function test_text(side)
  local no = side.choice % 2 == 0 and "!" or ""
  if side.choice <= 2 then return no .. "full_cube" end
  if side.choice <= 4 then return no .. "same" end
  return no .. "tag:" .. sb.trim(side.tag)
end

-- Why a box is none.
local function box_problem(b)
  for i, axis in ipairs { "x", "y", "z" } do
    local from, to, most = sb.f32(b[i]), sb.f32(b[i + 3]), MOST[axis]
    if not sb.finite(from) or not sb.finite(to) or from < 0 or to > most or from >= to then
      return "box " .. axis .. " range [" .. sb.float_text(from) .. ", " .. sb.float_text(to) .. "] must satisfy 0 <= min < max <= " .. sb.float_text(most)
    end
  end
end

local function read_part(p)
  if type(p) ~= "table" then return nil end
  local row = { state = sb.trim(sb.text(p.state, "")), sides = {}, boxes = {}, kept = sb.kept(p, PART) }
  if row.state == "" then return nil end
  for key, value in pairs(sb.table(p.when) or {}) do
    local side = sb.trim(tostring(key)):lower()
    local test = sb.contains(SIDES, side) and read_test(value)
    if not test then return nil end
    row.sides[side] = test
  end
  for i, b in ipairs(sb.table(p.boxes) or {}) do
    if type(b) ~= "table" or #b ~= 6 then return nil end
    local box = {}
    for n = 1, 6 do box[n] = sb.float(sb.double(b[n])) end
    if box_problem(box) then return nil end
    row.boxes[i] = box
  end
  row.boxes = mason.list(row.boxes)
  return row
end

local function choice(row, side) return row.sides[side] and row.sides[side].choice or 0 end

-- How many different things are asked: each is one bit of a cell's shape.
local function test_count(rows)
  local seen, count = {}, 0
  for _, row in ipairs(rows) do
    for side, test in pairs(row.sides) do
      if test.choice ~= 0 then
        local kind = (test.choice + 1) // 2
        local key = side .. ":" .. kind .. ":" .. (kind == 3 and sb.trim(test.tag) or "")
        if not seen[key] then seen[key], count = true, count + 1 end
      end
    end
  end
  return count
end

local function check(rows, asset)
  for i, row in ipairs(rows) do
    if sb.blank(row.state) then return "Part " .. i .. " has no state." end
    if not sb.contains(asset.states, row.state) then return "Part " .. i .. " names state '" .. row.state .. "', which this SBO lacks." end
  end
  for _, row in ipairs(rows) do
    for _, side in ipairs(SIDES) do
      if choice(row, side) >= TAG and sb.blank(row.sides[side].tag) then return "tag condition needs a tag" end
    end
    for _, box in ipairs(row.boxes) do
      local problem = box_problem(box)
      if problem then return problem end
    end
  end
  local tests = test_count(rows)
  if tests > MOST_TESTS then return tests .. " different neighbour tests; at most " .. MOST_TESTS .. " are allowed." end
end

local function draw_side(ui, row, i, s)
  local side = SIDES[s]
  local now = choice(row, side)
  ui.width(sb.COMBO)
  ui.combo("##mp_side_" .. i .. "_" .. s, CHOICES[now + 1], function()
    for c, name in ipairs(CHOICES) do
      if ui.selectable(name, c - 1 == now) then
        row.sides[side] = { choice = c - 1, tag = row.sides[side] and row.sides[side].tag or "" }
        ui.edit()
      end
    end
  end)
  if choice(row, side) >= TAG then
    ui.width(sb.COMBO)
    local tag = ui.input("##mp_tag_" .. i .. "_" .. s, row.sides[side].tag, "tag id")
    if tag then
      row.sides[side].tag = tag
      ui.edit()
    end
  end
end

local function draw_boxes(ui, row, i)
  for b, box in ipairs(row.boxes) do
    local at = i .. "_" .. b
    ui.width(sb.NAME)
    local least = ui.number3("min##mp_bmin_" .. at, { box[1], box[2], box[3] }, "%.3f")
    ui.width(sb.NAME)
    local most = ui.number3("max##mp_bmax_" .. at, { box[4], box[5], box[6] }, "%.3f")
    if least or most then
      least, most = least or { box[1], box[2], box[3] }, most or { box[4], box[5], box[6] }
      row.boxes[b] = { least[1], least[2], least[3], most[1], most[2], most[3] }
      ui.edit()
    end
    ui.same_line()
    if ui.small_button("x##mp_brm_" .. at) then
      table.remove(row.boxes, b)
      ui.edit()
      return
    end
  end
  if ui.small_button("+ box##mp_badd_" .. i) then
    row.boxes[#row.boxes + 1] = { 0.0, 0.0, 0.0, 1.0, 1.0, 1.0 }
    ui.edit()
  end
end

-- True: it is to go.
local function draw_part(ui, row, i, asset)
  ui.row()
  ui.cell()
  ui.width(sb.NAME)
  ui.combo("##mp_state_" .. i, row.state, function()
    for _, name in ipairs(asset.states) do
      if ui.selectable(name, name == row.state) then
        row.state = name
        ui.edit()
      end
    end
  end)
  for s = 1, #SIDES do
    ui.cell()
    draw_side(ui, row, i, s)
  end
  ui.cell()
  draw_boxes(ui, row, i)
  ui.cell()
  return ui.small_button("x##mp_rm_" .. i)
end

mason.form("multipart", {
  load = function(all, asset)
    local rows = {}
    for _, p in ipairs(sb.table(all.multipart) or {}) do rows[#rows + 1] = read_part(p) end
    return mason.list(rows)
  end,

  draw = function(ui, rows, asset)
    ui.heading("Parts")
    ui.wrapped("Each part draws one of this SBO's states when every side's condition holds. "
               .. "A side left at Any matches anything. Author the part meshes on the States tab.")
    if #rows == 0 then
      ui.dim("No parts: the block always draws its default model.")
    else
      ui.table("##multipart", { columns = COLUMNS, flags = { "borders", "row_bg", "fit", "scroll_x" } }, function()
        for i, row in ipairs(rows) do
          if draw_part(ui, row, i, asset) then
            table.remove(rows, i)
            ui.edit()
            break
          end
        end
      end)
    end
    if ui.button("Add part") then
      rows[#rows + 1] = { state = asset.states[1] or "", sides = {}, boxes = mason.list {} }
      ui.edit()
    end
    local problem = check(rows, asset)
    if problem then
      ui.colored(problem, 0xFFFF7359)
    elseif #rows > 0 then
      local tests = test_count(rows)
      ui.dim(tests .. " neighbour test(s): " .. (1 << tests) .. " shape(s).")
    end
  end,

  check = check,

  write = function(rows, all, asset)
    if check(rows, asset) then return end
    local out = {}
    for i, row in ipairs(rows) do
      local when, boxes = {}, {}
      for _, side in ipairs(SIDES) do
        if choice(row, side) > 0 then when[side] = test_text(row.sides[side]) end
      end
      for b, box in ipairs(row.boxes) do boxes[b] = sb.floats(box) end
      out[i] = sb.record(PART, {
        state = sb.trim(row.state),
        when = next(when) and sb.record(SIDES, when) or nil,
        boxes = #boxes > 0 and boxes or nil,
      }, sb.copy(row.kept))
    end
    all.multipart = #out > 0 and out or nil
  end,
})
