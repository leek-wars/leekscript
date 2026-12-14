-- LuaJIT (Lua 5.1) n'a pas le décalage << : bit.lshift, le reste est identique à la version Lua.
local function make(d)
	if d == 0 then return { false, false } end
	return { make(d - 1), make(d - 1) }
end

local function check(n)
	if not n[1] then return 1 end
	return 1 + check(n[1]) + check(n[2])
end

local minDepth, maxDepth = 4, 16
local function run()
	local total = check(make(maxDepth + 1))
	local longLived = make(maxDepth)
	for d = minDepth, maxDepth, 2 do
		local iterations = bit.lshift(1, maxDepth - d + minDepth)
		local c = 0
		for i = 1, iterations do
			c = c + check(make(d))
		end
		total = total + c
	end
	total = total + check(longLived)
	return total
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
