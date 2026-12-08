local function make(d)
	if d == 0 then return { false, false } end
	return { make(d - 1), make(d - 1) }
end

local function check(n)
	if not n[1] then return 1 end
	return 1 + check(n[1]) + check(n[2])
end

local minDepth, maxDepth = 4, 16
local total = check(make(maxDepth + 1))
local longLived = make(maxDepth)
for d = minDepth, maxDepth, 2 do
	local iterations = 1 << (maxDepth - d + minDepth)
	local c = 0
	for i = 1, iterations do
		c = c + check(make(d))
	end
	total = total + c
end
total = total + check(longLived)
print(total)
