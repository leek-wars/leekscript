-- Lua n'a pas de map/filter/reduce dans sa bibliothèque standard : ce sont les fonctions habituelles.
local function map(t, f)
	local r = {}
	for i = 1, #t do r[i] = f(t[i]) end
	return r
end

local function filter(t, f)
	local r, n = {}, 0
	for i = 1, #t do
		local v = t[i]
		if f(v) then n = n + 1; r[n] = v end
	end
	return r
end

local function reduce(t, f, init)
	local acc = init
	for i = 1, #t do acc = f(acc, t[i]) end
	return acc
end

local function makeAdder(k)
	return function(x) return x + k end
end

local n, iterations = 10000, 1500
local function run()
	local seed = 42
	local data = {}
	for i = 1, n do
		seed = seed * 48271 % 2147483647
		data[i] = seed % 1000
	end
	local total = 0
	for it = 0, iterations - 1 do
		local add = makeAdder(it)
		local mapped = map(data, function(x) return add(x) * 3 end)
		local filtered = filter(mapped, function(x) return x % 2 == 0 end)
		total = total + reduce(filtered, function(acc, x) return acc + x end, 0)
	end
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
