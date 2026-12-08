n = 1500000
seed = 42
ints = {}
for i in range(n):
    seed = seed * 48271 % 2147483647
    ints[seed] = i
total = 0
seed = 42
for i in range(n):
    seed = seed * 48271 % 2147483647
    total += ints[seed]
    if i in ints:
        total += 1

words = {}
distinct = 0
for i in range(n):
    seed = seed * 48271 % 2147483647
    w = "w" + str(seed % 20000)
    if w not in words:
        words[w] = 1
        distinct += 1
    else:
        words[w] += 1
for i in range(1000):
    c = words.get("w" + str(i))
    if c is not None:
        total += c * i
print(total + distinct)
