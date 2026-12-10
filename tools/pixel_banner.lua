-- DolphyX animated README banner.
-- Run from the repository root:
--   Aseprite.exe -b --script tools/pixel_banner.lua
local ROOT = app.fs.currentPath
local ART = ROOT .. "/tools/art"
local ASSETS = ROOT .. "/assets"
app.fs.makeDirectory(ART)
app.fs.makeDirectory(ASSETS)

local W, H = 480, 160
local FRAMES = 12
local DURATION_MS = 90

local spr = Sprite(W, H, ColorMode.RGB)
spr.layers[1].name = "banner"
for i = 2, FRAMES do spr:newFrame() end

local function col(v, a) return app.pixelColor.rgba(v, v, v, a or 255) end
local BG = col(10)
local GRID = col(19)
local DARK = col(30)
local MID = col(74)
local LIGHT = col(132)
local PALE = col(190)
local WHITE = col(238)
local CYAN = app.pixelColor.rgba(86, 204, 242, 255)

-- 5x7 bitmap font -----------------------------------------------------------
local FONT = {
  D = { "####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####." },
  O = { ".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###." },
  L = { "#....", "#....", "#....", "#....", "#....", "#....", "#####" },
  P = { "####.", "#...#", "#...#", "####.", "#....", "#....", "#...." },
  H = { "#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#" },
  Y = { "#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.." },
  X = { "#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#" },
  B = { "####.", "#...#", "#...#", "####.", "#...#", "#...#", "####." },
  E = { "#####", "#....", "#....", "####.", "#....", "#....", "#####" },
  F = { "#####", "#....", "#....", "####.", "#....", "#....", "#...." },
  I = { "#####", "..#..", "..#..", "..#..", "..#..", "..#..", "#####" },
  R = { "####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#" },
  N = { "#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#" },
  C = { ".###.", "#...#", "#....", "#....", "#....", "#...#", ".###." },
  A = { ".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#" },
  S = { ".####", "#....", "#....", ".###.", "....#", "....#", "####." },
  M = { "#...#", "##.##", "#.#.#", "#...#", "#...#", "#...#", "#...#" },
  ["-"] = { ".....", ".....", ".....", "#####", ".....", ".....", "....." },
  ["."] = { ".....", ".....", ".....", ".....", ".....", "..#..", "..#.." },
  ["/"] = { "....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...." },
  [" "] = { ".....", ".....", ".....", ".....", ".....", ".....", "....." },
}

local function glyph(ch)
  return FONT[ch] or FONT[" "]
end

local function textWidth(str, scale)
  return (#str * 6 - 1) * scale
end

local function drawText(img, str, x0, y0, scale, colorAt)
  local cx = x0
  for i = 1, #str do
    local g = glyph(str:sub(i, i))
    for row = 1, 7 do
      local line = g[row]
      for c = 1, 5 do
        if line:sub(c, c) == "#" then
          for dy = 0, scale - 1 do
            for dx = 0, scale - 1 do
              local x = cx + (c - 1) * scale + dx
              local y = y0 + (row - 1) * scale + dy
              if x >= 0 and y >= 0 and x < W and y < H then
                img:drawPixel(x, y, colorAt(x, y))
              end
            end
          end
        end
      end
    end
    cx = cx + 6 * scale
  end
end

-- drawing helpers -----------------------------------------------------------
local function px(img, x, y, c)
  if x >= 0 and y >= 0 and x < W and y < H then img:drawPixel(x, y, c) end
end

local function rect(img, x0, y0, x1, y1, c)
  for y = y0, y1 do
    for x = x0, x1 do px(img, x, y, c) end
  end
end

local function ellipse(img, cx, cy, rx, ry, c)
  for y = -ry, ry do
    for x = -rx, rx do
      if (x * x) / (rx * rx) + (y * y) / (ry * ry) <= 1 then px(img, cx + x, cy + y, c) end
    end
  end
end

local function tri(img, x1, y1, x2, y2, x3, y3, c)
  local minY = math.min(y1, y2, y3)
  local maxY = math.max(y1, y2, y3)
  for y = minY, maxY do
    local xs = {}
    local function edge(ax, ay, bx, by)
      if ay ~= by and y >= math.min(ay, by) and y <= math.max(ay, by) then
        xs[#xs + 1] = ax + (bx - ax) * (y - ay) / (by - ay)
      end
    end
    edge(x1, y1, x2, y2)
    edge(x2, y2, x3, y3)
    edge(x3, y3, x1, y1)
    if #xs >= 2 then
      table.sort(xs)
      for x = math.floor(xs[1] + 0.5), math.floor(xs[#xs] + 0.5) do px(img, x, y, c) end
    end
  end
end

-- deterministic pseudo-random for stars ------------------------------------
local function rnd(n) return (n * 1103515245 + 12345) % 2147483648 end

local STARS = {}
for i = 1, 34 do
  STARS[i] = {
    x = 8 + rnd(i * 37) % (W - 16),
    y = 6 + rnd(i * 73) % 120,
    p = i % 4,
  }
end

local function background(img, f)
  rect(img, 0, 0, W - 1, H - 1, BG)
  -- moving measurement grid
  local off = (f * 2) % 16
  for y = 0, H - 1, 16 do
    rect(img, 0, y, W - 1, y, GRID)
  end
  for x = off, W - 1, 16 do
    for y = 0, H - 1 do px(img, x, y, GRID) end
  end
  -- centre glow bands
  for i = 0, 22 do
    local v = 10 + math.floor((1 - i / 22.0) * 7)
    rect(img, 0, 20 + i * 4, W - 1, 23 + i * 4, col(v))
  end
  -- stars
  for i, s in ipairs(STARS) do
    local phase = (f + i) % 12
    local c = MID
    if phase < 3 then c = WHITE elseif phase < 6 then c = PALE end
    px(img, s.x, s.y, c)
    if s.p == 0 and phase < 4 then
      px(img, s.x + 1, s.y, DARK)
      px(img, s.x, s.y + 1, DARK)
    end
  end
end

-- dolphin mascot ------------------------------------------------------------
local function dolphin(img, ox, oy, f)
  local flap = math.floor(f / 3) % 2
  local bob = math.sin(f * math.pi / 6.0)
  oy = oy + math.floor(bob * 2.0 + 0.5)

  -- tail fluke
  if flap == 0 then
    tri(img, ox + 2, oy + 6, ox + 16, oy + 16, ox + 14, oy + 20, WHITE)
    tri(img, ox + 2, oy + 30, ox + 16, oy + 24, ox + 14, oy + 20, LIGHT)
  else
    tri(img, ox + 2, oy + 10, ox + 16, oy + 18, ox + 14, oy + 22, WHITE)
    tri(img, ox + 2, oy + 34, ox + 16, oy + 26, ox + 14, oy + 22, LIGHT)
  end
  rect(img, ox + 10, oy + 16, ox + 20, oy + 24, WHITE)

  -- body
  ellipse(img, ox + 34, oy + 20, 24, 12, WHITE)
  for y = oy + 20, oy + 32 do
    for x = ox + 10, ox + 58 do
      local dx = (x - (ox + 34)) / 24.0
      local dy = (y - (oy + 20)) / 12.0
      if dx * dx + dy * dy <= 1 then px(img, x, y, LIGHT) end
    end
  end
  for y = oy + 26, oy + 32 do
    for x = ox + 14, ox + 54 do
      local dx = (x - (ox + 34)) / 24.0
      local dy = (y - (oy + 20)) / 12.0
      if dx * dx + dy * dy <= 1 then px(img, x, y, MID) end
    end
  end

  -- melon and beak
  ellipse(img, ox + 50, oy + 12, 8, 6, WHITE)
  tri(img, ox + 56, oy + 18, ox + 74, oy + 22, ox + 56, oy + 25, WHITE)
  tri(img, ox + 56, oy + 25, ox + 72, oy + 25, ox + 56, oy + 28, LIGHT)
  rect(img, ox + 58, oy + 26, ox + 70, oy + 26, DARK)

  -- eye: blink on the last two frames of the cycle
  if f == 10 or f == 11 then
    rect(img, ox + 50, oy + 13, ox + 55, oy + 13, DARK)
  else
    rect(img, ox + 50, oy + 11, ox + 55, oy + 16, col(8))
    rect(img, ox + 51, oy + 12, ox + 52, oy + 13, WHITE)
    rect(img, ox + 49, oy + 9, ox + 56, oy + 9, LIGHT)
  end

  -- dorsal fin (wags with the tail)
  if flap == 0 then
    tri(img, ox + 26, oy + 8, ox + 38, oy + 8, ox + 32, oy - 4, WHITE)
  else
    tri(img, ox + 28, oy + 8, ox + 40, oy + 8, ox + 36, oy - 2, WHITE)
  end
  tri(img, ox + 32, oy - 4, ox + 38, oy + 8, ox + 42, oy + 10, LIGHT)

  -- pectoral fin
  local fin = (f % 4 < 2) and 2 or 0
  tri(img, ox + 34, oy + 26, ox + 42, oy + 28, ox + 26, oy + 40 + fin, LIGHT)
  tri(img, ox + 26, oy + 40 + fin, ox + 42, oy + 28, ox + 36, oy + 40 + fin, MID)

  -- rim light
  for x = ox + 14, ox + 52 do px(img, x, oy + 9, WHITE) end
end

local function bubbles(img, f)
  for i = 1, 7 do
    local base = (i * 23) % 96
    local x = 96 + (i * 17) % 26 + math.floor(math.sin((f + i) * 0.6) * 2)
    local y = 118 - ((f * 5 + i * 13) % 92)
    local r = 1 + i % 2
    ellipse(img, x, y, r, r, (i % 3 == 0) and PALE or MID)
  end
end

-- animated telemetry bars ---------------------------------------------------
local function telemetry(img, f)
  local x0, baseY = 404, 118
  for i = 0, 7 do
    local h = 10 + (rnd(i * 31 + f * 7) % 46)
    if i == 4 then h = h + 8 end
    local x = x0 + i * 9
    rect(img, x, baseY - h, x + 4, baseY, (i % 3 == 0) and PALE or MID)
    if h > 34 then px(img, x + 1, baseY - h - 2, WHITE) end
  end
  -- baseline
  rect(img, x0 - 2, baseY + 2, x0 + 88, baseY + 2, DARK)
end

-- per-frame render ----------------------------------------------------------
for f = 0, FRAMES - 1 do
  local img = Image(W, H)
  background(img, f)

  dolphin(img, 26, 74, f)
  bubbles(img, f)
  telemetry(img, f)

  -- wordmark with a slow highlight sweep
  local sweep = 150 + ((f * 9) % 260)
  drawText(img, "DOLPHYX", 150, 46, 5, function(x, y)
    if x >= sweep - 10 and x <= sweep + 10 then return WHITE end
    return PALE
  end)

  drawText(img, "BLE  IR  NFC  LAN", 151, 98, 2, function() return MID end)

  -- glitch tear on two frames
  if f == 7 or f == 8 then
    local gy = 58 + (f - 7) * 14
    rect(img, 150, gy, 380, gy + 1, BG)
    rect(img, 154, gy, 380, gy, PALE)
  end

  -- CRT sweep line
  local sy = (f * 14 + 4) % (H - 2)
  rect(img, 0, sy, W - 1, sy, PALE)
  for x = 0, W - 1, 3 do px(img, x, sy + 1, MID) end

  -- cyan status pulse (brand accent)
  local pulse = (f % 6 < 3)
  rect(img, W - 14, 12, W - 8, 18, pulse and CYAN or DARK)
  px(img, W - 17, 15, pulse and CYAN or DARK)

  -- frame border
  rect(img, 0, 0, W - 1, 0, DARK)
  rect(img, 0, H - 1, W - 1, H - 1, DARK)
  rect(img, 0, 0, 0, H - 1, DARK)
  rect(img, W - 1, 0, W - 1, H - 1, DARK)

  spr:newCel(spr.layers[1], f + 1, img, Point(0, 0))
end

for i = 1, FRAMES do
  spr.frames[i].duration = DURATION_MS
end
spr:newTag(1, FRAMES).name = "loop"

spr.filename = ART .. "/px_banner.aseprite"
spr:saveAs(ART .. "/px_banner.aseprite")

app.command.ExportSpriteSheet{
  ui = false,
  type = SpriteSheetType.HORIZONTAL,
  textureFilename = ART .. "/px_banner_sheet.png",
  dataFilename = ART .. "/px_banner.json",
  dataFormat = SpriteSheetDataFormat.JSON_ARRAY,
  trim = false, borderPadding = 0, shapePadding = 0, innerPadding = 0,
}

spr:saveAs(ASSETS .. "/banner.gif")
print("banner ok")
