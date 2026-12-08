local n = 1500000
local seed = 42
local ints = {}
for i = 0, n - 1 do
	seed = seed * 48271 % 2147483647
	ints[seed] = i
end
local sum = 0
seed = 42
for i = 0, n - 1 do
	seed = seed * 48271 % 2147483647
	sum = sum + ints[seed]
	if ints[i] ~= nil then sum = sum + 1 end
end

local words = {}
local distinct = 0
for i = 0, n - 1 do
	seed = seed * 48271 % 2147483647
	local w = "w" .. (seed % 20000)
	local c = words[w]
	if c == nil then
		words[w] = 1
		distinct = distinct + 1
	else
		words[w] = c + 1
	end
end
for i = 0, 999 do
	local c = words["w" .. i]
	if c ~= nil then sum = sum + c * i end
end
print(sum + distinct)
