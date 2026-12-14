-- Positions à partir de 0 comme dans les autres langages : string.find rend une position à partir de 1.
local function split(s, sep)
	local r = {}
	local pos = 1
	while true do
		local k = string.find(s, sep, pos, true)
		if k == nil then break end
		r[#r + 1] = string.sub(s, pos, k - 1)
		pos = k + #sep
	end
	r[#r + 1] = string.sub(s, pos)
	return r
end

local ROUNDS = 15000
local function run()
	local seed = 42
	local total = 0
	for r = 1, ROUNDS do
		local parts = {}
		for i = 1, 200 do
			seed = seed * 48271 % 2147483647
			parts[#parts + 1] = "w" .. (seed % 1000)
		end
		local s = table.concat(parts, ",")
		total = total + #s
		local s2 = string.gsub(s, "w1", "X")
		total = total + #s2
		local pieces = split(s2, ",")
		total = total + #pieces
		local k = string.find(s2, "X5", 1, true)
		total = total + (k == nil and -1 or k - 1)
		local acc = ""
		for _, p in ipairs(pieces) do
			if #p > 2 then
				acc = acc .. p
			end
		end
		total = total + #acc
		local nines = 0
		local len = #acc
		for j = 1, len do
			if string.sub(acc, j, j) == "9" then
				nines = nines + 1
			end
		end
		total = total + nines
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
