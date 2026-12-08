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

local a = randomMatrix()
local b = randomMatrix()
local c = multiply(a, b)
local sum = 0.0
for i = 1, N do
	for j = 1, N do
		sum = sum + c[i][j]
	end
end
print(math.floor(sum * 1e6))
