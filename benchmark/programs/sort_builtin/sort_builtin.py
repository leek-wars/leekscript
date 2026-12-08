n = 2000000
seed = 42
values = []
for i in range(n):
    seed = seed * 48271 % 2147483647
    values.append(seed % 1000000)
values.sort()
checksum = 0
for i in range(n):
    checksum += values[i] * (i % 1000)
print(checksum)
