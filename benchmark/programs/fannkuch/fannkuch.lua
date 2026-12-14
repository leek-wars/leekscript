-- Tableaux Lua 1-indexés : l'élément d'indice i (0-indexé dans les autres langages) est en t[i + 1].
local function fannkuch(n)
	local perm, perm1, count = {}, {}, {}
	for i = 1, n do
		perm[i] = 0
		perm1[i] = i - 1
		count[i] = 0
	end
	local maxFlips = 0
	local permCount = 0
	local checksum = 0
	local r = n
	while true do
		while r ~= 1 do
			count[r] = r
			r = r - 1
		end
		for i = 1, n do perm[i] = perm1[i] end
		local flips = 0
		local k = perm[1]
		while k ~= 0 do
			local i = 1
			local j = k + 1
			while i < j do
				local t = perm[i]
				perm[i] = perm[j]
				perm[j] = t
				i = i + 1
				j = j - 1
			end
			flips = flips + 1
			k = perm[1]
		end
		if flips > maxFlips then maxFlips = flips end
		if permCount % 2 == 0 then
			checksum = checksum + flips
		else
			checksum = checksum - flips
		end
		-- permutation suivante
		while true do
			if r == n then return checksum * 1000 + maxFlips end
			local perm0 = perm1[1]
			for i = 1, r do perm1[i] = perm1[i + 1] end
			perm1[r + 1] = perm0
			count[r + 1] = count[r + 1] - 1
			if count[r + 1] > 0 then break end
			r = r + 1
		end
		permCount = permCount + 1
	end
end

local function run()
	return fannkuch(10)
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
