-- LuaJIT (Lua 5.1) n'a pas la division entière // : math.floor(a / b), le reste est identique à la version Lua.
-- Indices de case à partir de 0 comme dans les autres langages ; tableau Lua à l'indice c + 1.
local W = 60
local H = 60

local function bfs(grid, dist, queue, start)
	for i = 1, W * H do
		dist[i] = -1
	end
	local head = 0
	local tail = 0
	queue[tail + 1] = start
	tail = tail + 1
	dist[start + 1] = 0
	local total = 0
	while head < tail do
		local c = queue[head + 1]
		head = head + 1
		local d = dist[c + 1]
		total = total + d
		local x = c % W
		local y = math.floor(c / W)
		if x > 0 then
			local n = c - 1
			if grid[n + 1] == 0 and dist[n + 1] == -1 then
				dist[n + 1] = d + 1
				queue[tail + 1] = n
				tail = tail + 1
			end
		end
		if x < W - 1 then
			local n = c + 1
			if grid[n + 1] == 0 and dist[n + 1] == -1 then
				dist[n + 1] = d + 1
				queue[tail + 1] = n
				tail = tail + 1
			end
		end
		if y > 0 then
			local n = c - W
			if grid[n + 1] == 0 and dist[n + 1] == -1 then
				dist[n + 1] = d + 1
				queue[tail + 1] = n
				tail = tail + 1
			end
		end
		if y < H - 1 then
			local n = c + W
			if grid[n + 1] == 0 and dist[n + 1] == -1 then
				dist[n + 1] = d + 1
				queue[tail + 1] = n
				tail = tail + 1
			end
		end
	end
	return total
end

local function run()
	local seed = 42
	local grid = {}
	local dist = {}
	local queue = {}
	for i = 1, W * H do
		seed = seed * 48271 % 2147483647
		grid[i] = (seed % 100 < 20) and 1 or 0
		dist[i] = -1
		queue[i] = 0
	end
	local total = 0
	for s = 0, W * H - 1, 2 do
		if grid[s + 1] == 0 then
			total = total + bfs(grid, dist, queue, s)
		end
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
