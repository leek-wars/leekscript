-- Les tableaux Lua commencent à 1 : la case du nombre k est isPrime[k + 1].
local function sieve(n)
	local isPrime = {}
	for k = 1, n + 1 do
		isPrime[k] = true
	end
	isPrime[1] = false
	isPrime[2] = false
	local i = 2
	while i * i <= n do
		if isPrime[i + 1] then
			for j = i * i, n, i do
				isPrime[j + 1] = false
			end
		end
		i = i + 1
	end
	local count = 0
	for k = 1, n + 1 do
		if isPrime[k] then count = count + 1 end
	end
	return count
end

local function run()
	return sieve(10000000)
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
