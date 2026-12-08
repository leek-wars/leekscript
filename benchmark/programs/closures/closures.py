from functools import reduce


def make_adder(k):
    return lambda x: x + k


n, iterations = 10000, 1500
seed = 42
data = []
for i in range(n):
    seed = seed * 48271 % 2147483647
    data.append(seed % 1000)
total = 0
for it in range(iterations):
    add = make_adder(it)
    mapped = list(map(lambda x: add(x) * 3, data))
    filtered = list(filter(lambda x: x % 2 == 0, mapped))
    total += reduce(lambda acc, x: acc + x, filtered, 0)
print(total)
