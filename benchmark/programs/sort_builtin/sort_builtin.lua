local n = 2000000
local seed = 42
local values = {}
for i = 1, n do
	seed = seed * 48271 % 2147483647
	values[i] = seed % 1000000
end
table.sort(values)
local checksum = 0
for i = 0, n - 1 do
	checksum = checksum + values[i + 1] * (i % 1000)
end
print(checksum)
