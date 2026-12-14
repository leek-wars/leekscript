-- LuaJIT (Lua 5.1) : print n'écrit que 14 chiffres significatifs d'un nombre, d'où string.format ; le reste est identique à la version Lua.
local n = 2000000
local function run()
	local seed = 42
	local values = {}
	for i = 1, n do
		seed = seed * 48271 % 2147483647
		values[i] = seed % 1000000
	end
	table.sort(values)
	local checksum = 0
	for i = 0, n - 1 do
		checksum = checksum + values[i + 1] * (i % 1000)
	end
	return checksum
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
print(string.format("%d", result))
io.stderr:write('{"times_ns":[', table.concat(times, ","), ']}\n')
