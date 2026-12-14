-- LuaJIT (Lua 5.1) n'a pas la division entière // : math.floor(a / b), le reste est identique à la version Lua.
local function collatz(limit)
	local bestStart = 0
	local bestLength = 0
	for start = 1, limit - 1 do
		local n = start
		local length = 1
		while n ~= 1 do
			if n % 2 == 0 then
				n = math.floor(n / 2)
			else
				n = 3 * n + 1
			end
			length = length + 1
		end
		if length > bestLength then
			bestLength = length
			bestStart = start
		end
	end
	return bestStart * 1000 + bestLength
end

local function run()
	return collatz(300000)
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
