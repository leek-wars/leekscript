local Vec2 = {}
Vec2.__index = Vec2

function Vec2.new(x, y)
	return setmetatable({ x = x, y = y }, Vec2)
end

function Vec2:add(o) return Vec2.new(self.x + o.x, self.y + o.y) end
function Vec2:scale(k) return Vec2.new(self.x * k, self.y * k) end
function Vec2:length() return math.sqrt(self.x * self.x + self.y * self.y) end

local n, steps = 1000, 3000
local seed = 42
local positions, velocities = {}, {}
for i = 0, n - 1 do
	positions[i + 1] = Vec2.new(i % 10, i // 10)
	seed = seed * 48271 % 2147483647
	local vx = (seed % 2001 - 1000) / 1000
	seed = seed * 48271 % 2147483647
	local vy = (seed % 2001 - 1000) / 1000
	velocities[i + 1] = Vec2.new(vx, vy)
end
for s = 1, steps do
	for i = 1, n do
		positions[i] = positions[i]:add(velocities[i]:scale(0.5))
		if positions[i]:length() > 100 then
			velocities[i] = velocities[i]:scale(-1)
		end
	end
end
local total = 0.0
for i = 1, n do total = total + positions[i]:length() end
print(math.floor(total * 1000))
