-- LuaJIT (Lua 5.1) n'a pas la division entière // : math.floor(a / b), le reste est identique à la version Lua.
local N = 500

local function a(i, j)
	return 1.0 / (math.floor((i + j) * (i + j + 1) / 2) + i + 1)
end

-- A * v (indices de 0 à N-1 dans la formule, tables Lua indexées à partir de 1)
local function multAv(v)
	local out = {}
	for i = 0, N - 1 do
		local s = 0.0
		for j = 0, N - 1 do
			s = s + a(i, j) * v[j + 1]
		end
		out[#out + 1] = s
	end
	return out
end

-- transposée(A) * v
local function multAtv(v)
	local out = {}
	for i = 0, N - 1 do
		local s = 0.0
		for j = 0, N - 1 do
			s = s + a(j, i) * v[j + 1]
		end
		out[#out + 1] = s
	end
	return out
end

local function multAtAv(v)
	return multAtv(multAv(v))
end

local function run()
	local u = {}
	for i = 1, N do
		u[#u + 1] = 1.0
	end
	local v = {}
	for k = 1, 10 do
		v = multAtAv(u)
		u = multAtAv(v)
	end
	local vBv, vv = 0.0, 0.0
	for i = 1, N do
		vBv = vBv + u[i] * v[i]
		vv = vv + v[i] * v[i]
	end
	return math.floor(math.sqrt(vBv / vv) * 1e12)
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
