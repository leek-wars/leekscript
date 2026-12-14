local W = 600
local H = 600
local MAX_ITER = 50
local function run()
	local inside = 0
	local total = 0
	for y = 0, H - 1 do
		local ci = 2.0 * y / H - 1.0
		for x = 0, W - 1 do
			local cr = 2.0 * x / W - 1.5
			local zr, zi, tr, ti = 0.0, 0.0, 0.0, 0.0
			local i = 0
			while i < MAX_ITER and tr + ti <= 4.0 do
				zi = 2.0 * zr * zi + ci
				zr = tr - ti + cr
				tr = zr * zr
				ti = zi * zi
				i = i + 1
			end
			total = total + i
			if i == MAX_ITER then inside = inside + 1 end
		end
	end
	return inside * 100000000 + total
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
