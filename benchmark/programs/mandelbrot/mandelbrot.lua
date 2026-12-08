local W = 600
local H = 600
local MAX_ITER = 50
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
print(inside * 100000000 + total)
