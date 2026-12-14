local n = 1500000
local function run()
	local seed = 42
	local ints = {}
	for i = 0, n - 1 do
		seed = seed * 48271 % 2147483647
		ints[seed] = i
	end
	local sum = 0
	seed = 42
	for i = 0, n - 1 do
		seed = seed * 48271 % 2147483647
		sum = sum + ints[seed]
		if ints[i] ~= nil then sum = sum + 1 end
	end

	local words = {}
	local distinct = 0
	for i = 0, n - 1 do
		seed = seed * 48271 % 2147483647
		local w = "w" .. (seed % 20000)
		local c = words[w]
		if c == nil then
			words[w] = 1
			distinct = distinct + 1
		else
			words[w] = c + 1
		end
	end
	for i = 0, 999 do
		local c = words["w" .. i]
		if c ~= nil then sum = sum + c * i end
	end
	return sum + distinct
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
