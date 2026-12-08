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
print(total)
