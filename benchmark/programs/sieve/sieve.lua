-- Les tableaux Lua commencent à 1 : la case du nombre k est isPrime[k + 1].
local function sieve(n)
	local isPrime = {}
	for k = 1, n + 1 do
		isPrime[k] = true
	end
	isPrime[1] = false
	isPrime[2] = false
	local i = 2
	while i * i <= n do
		if isPrime[i + 1] then
			for j = i * i, n, i do
				isPrime[j + 1] = false
			end
		end
		i = i + 1
	end
	local count = 0
	for k = 1, n + 1 do
		if isPrime[k] then count = count + 1 end
	end
	return count
end

print(sieve(10000000))
