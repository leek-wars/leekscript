import math

N = 500


def a(i, j):
    return 1.0 / ((i + j) * (i + j + 1) // 2 + i + 1)


# A * v
def mult_av(v):
    out = []
    for i in range(N):
        s = 0.0
        for j in range(N):
            s += a(i, j) * v[j]
        out.append(s)
    return out


# transposée(A) * v
def mult_atv(v):
    out = []
    for i in range(N):
        s = 0.0
        for j in range(N):
            s += a(j, i) * v[j]
        out.append(s)
    return out


def mult_atav(v):
    return mult_atv(mult_av(v))


u = []
for i in range(N):
    u.append(1.0)
v = []
for k in range(10):
    v = mult_atav(u)
    u = mult_atav(v)
vBv = vv = 0.0
for i in range(N):
    vBv += u[i] * v[i]
    vv += v[i] * v[i]
print(math.floor(math.sqrt(vBv / vv) * 1e12))
