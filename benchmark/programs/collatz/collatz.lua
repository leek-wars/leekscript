local function collatz(limit)
	local bestStart = 0
	local bestLength = 0
	for start = 1, limit - 1 do
		local n = start
		local length = 1
		while n ~= 1 do
			if n % 2 == 0 then
				n = n // 2
			else
				n = 3 * n + 1
			end
			length = length + 1
		end
		if length > bestLength then
			bestLength = length
			bestStart = start
		end
	end
	return bestStart * 1000 + bestLength
end

print(collatz(300000))
