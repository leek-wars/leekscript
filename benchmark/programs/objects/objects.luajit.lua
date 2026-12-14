-- LuaJIT (Lua 5.1) n'a pas la division entière // : math.floor(a / b), le reste est identique à la version Lua.
local Vec2 = {}
Vec2.__index = Vec2

function Vec2.new(x, y)
	return setmetatable({ x = x, y = y }, Vec2)
end

function Vec2:add(o) return Vec2.new(self.x + o.x, self.y + o.y) end
function Vec2:scale(k) return Vec2.new(self.x * k, self.y * k) end
function Vec2:length() return math.sqrt(self.x * self.x + self.y * self.y) end

local n, steps = 1000, 3000
local function run()
	local seed = 42
	local positions, velocities = {}, {}
	for i = 0, n - 1 do
		positions[i + 1] = Vec2.new(i % 10, math.floor(i / 10))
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
	return math.floor(total * 1000)
end

-- Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (os.clock : temps processeur, la bibliothèque standard n'a pas d'horloge monotone)
local runs = tonumber(os.getenv("LSBENCH_RUNS")) or 1
local times = {}
local result
for k = 1, runs do
	local t0 = os.clock()
	local r = run()
	local dt = os.clock() - t0
	times[k] = string.format("%d", math.floor(dt * 1e9 + 0.5))
	if k == 1 then
		result = r
	elseif r ~= result then
		io.stderr:write("résultat différent à l'appel " .. k .. "\n")
		os.exit(1)
	end
end
print(result)
io.stderr:write('{"times_ns":[', table.concat(times, ","), ']}\n')
