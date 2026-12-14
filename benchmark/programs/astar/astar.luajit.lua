-- LuaJIT (Lua 5.1) n'a pas la division entière // : math.floor(a / b), le reste est identique à la version Lua.
-- Indices de case et de tas à partir de 0 comme dans les autres langages ; tableau Lua à l'indice i + 1.
local W = 50
local H = 50
local PAIRS = 8000
local INF = 1000000000

local function heapPush(heap, size, key)
	local i = size
	heap[i + 1] = key
	while i > 0 do
		local parent = math.floor((i - 1) / 2)
		if heap[parent + 1] <= heap[i + 1] then break end
		local tmp = heap[parent + 1]
		heap[parent + 1] = heap[i + 1]
		heap[i + 1] = tmp
		i = parent
	end
	return size + 1
end

-- Retire la racine : le dernier élément remonte à sa place et redescend. Rend la nouvelle taille.
local function heapPop(heap, size)
	size = size - 1
	heap[1] = heap[size + 1]
	local i = 0
	while true do
		local left = 2 * i + 1
		local right = left + 1
		local smallest = i
		if left < size and heap[left + 1] < heap[smallest + 1] then smallest = left end
		if right < size and heap[right + 1] < heap[smallest + 1] then smallest = right end
		if smallest == i then break end
		local tmp = heap[smallest + 1]
		heap[smallest + 1] = heap[i + 1]
		heap[i + 1] = tmp
		i = smallest
	end
	return size
end

local function heuristic(c, goal)
	return math.abs(c % W - goal % W) + math.abs(math.floor(c / W) - math.floor(goal / W))
end

local function astar(grid, g, closed, heap, start, goal)
	for i = 1, W * H do
		g[i] = INF
		closed[i] = 0
	end
	local size = 0
	g[start + 1] = 0
	size = heapPush(heap, size, heuristic(start, goal) * 4096 + start)
	while size > 0 do
		local key = heap[1]
		size = heapPop(heap, size)
		local c = key % 4096
		if c == goal then return g[c + 1] end
		if closed[c + 1] ~= 1 then
			closed[c + 1] = 1
			local x = c % W
			local y = math.floor(c / W)
			local ng = g[c + 1] + 1
			if x > 0 then
				local n = c - 1
				if grid[n + 1] == 0 and closed[n + 1] == 0 and ng < g[n + 1] then
					g[n + 1] = ng
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
				end
			end
			if x < W - 1 then
				local n = c + 1
				if grid[n + 1] == 0 and closed[n + 1] == 0 and ng < g[n + 1] then
					g[n + 1] = ng
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
				end
			end
			if y > 0 then
				local n = c - W
				if grid[n + 1] == 0 and closed[n + 1] == 0 and ng < g[n + 1] then
					g[n + 1] = ng
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
				end
			end
			if y < H - 1 then
				local n = c + W
				if grid[n + 1] == 0 and closed[n + 1] == 0 and ng < g[n + 1] then
					g[n + 1] = ng
					size = heapPush(heap, size, (ng + heuristic(n, goal)) * 4096 + n)
				end
			end
		end
	end
	return -1
end

local function run()
	local seed = 42
	local grid = {}
	local g = {}
	local closed = {}
	local heap = {}
	for i = 1, W * H do
		seed = seed * 48271 % 2147483647
		grid[i] = (seed % 100 < 20) and 1 or 0
		g[i] = INF
		closed[i] = 0
	end
	for i = 1, 4 * W * H do
		heap[i] = 0
	end
	local total = 0
	for p = 1, PAIRS do
		seed = seed * 48271 % 2147483647
		local start = seed % (W * H)
		seed = seed * 48271 % 2147483647
		local goal = seed % (W * H)
		if grid[start + 1] == 0 and grid[goal + 1] == 0 then
			total = total + astar(grid, g, closed, heap, start, goal)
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
