local N = 500

local function a(i, j)
	return 1.0 / ((i + j) * (i + j + 1) // 2 + i + 1)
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
print(math.floor(math.sqrt(vBv / vv) * 1e12))
