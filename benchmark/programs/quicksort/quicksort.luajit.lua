-- LuaJIT (Lua 5.1) n'a pas la division entière // : math.floor(a / b), le reste est identique à la version Lua.
-- Tableaux Lua 1-indexés : les bornes lo et hi vont de 1 à n.
local function quicksort(a, lo, hi)
	local i = lo
	local j = hi
	local p = a[math.floor((lo + hi) / 2)]
	while i <= j do
		while a[i] < p do i = i + 1 end
		while a[j] > p do j = j - 1 end
		if i <= j then
			local t = a[i]
			a[i] = a[j]
			a[j] = t
			i = i + 1
			j = j - 1
		end
	end
	if lo < j then quicksort(a, lo, j) end
	if i < hi then quicksort(a, i, hi) end
end

local function run()
	local n = 1000000
	local a = {}
	local seed = 42
	for k = 1, n do
		seed = seed * 48271 % 2147483647
		a[k] = seed
	end
	quicksort(a, 1, n)
	local s = 0
	for k = 1, n do
		s = (s * 31 + a[k]) % 1000000007
	end
	return s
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
