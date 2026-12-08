import math

N = 300
seed = 42


def next_random():
    global seed
    seed = seed * 48271 % 2147483647
    return seed / 2147483647


def random_matrix():
    m = []
    for i in range(N):
        row = []
        for j in range(N):
            row.append(next_random())
        m.append(row)
    return m


def multiply(a, b):
    c = []
    for i in range(N):
        row = []
        for j in range(N):
            s = 0.0
            for k in range(N):
                s += a[i][k] * b[k][j]
            row.append(s)
        c.append(row)
    return c


a = random_matrix()
b = random_matrix()
c = multiply(a, b)
total = 0.0
for i in range(N):
    for j in range(N):
        total += c[i][j]
print(math.floor(total * 1e6))
