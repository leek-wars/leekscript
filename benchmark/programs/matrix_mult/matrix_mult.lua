local N = 300
local seed = 42

local function nextRandom()
	seed = seed * 48271 % 2147483647
	return seed / 2147483647
end

local function randomMatrix()
	local m = {}
	for i = 1, N do
		local row = {}
		for j = 1, N do
			row[#row + 1] = nextRandom()
		end
		m[#m + 1] = row
	end
	return m
end

local function multiply(a, b)
	local c = {}
	for i = 1, N do
		local row = {}
		for j = 1, N do
			local s = 0.0
			for k = 1, N do
				s = s + a[i][k] * b[k][j]
			end
			row[#row + 1] = s
		end
		c[#c + 1] = row
	end
	return c
end

local function run()
	seed = 42
	local a = randomMatrix()
	local b = randomMatrix()
	local c = multiply(a, b)
	local sum = 0.0
	for i = 1, N do
		for j = 1, N do
			sum = sum + c[i][j]
		end
	end
	return math.floor(sum * 1e6)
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
