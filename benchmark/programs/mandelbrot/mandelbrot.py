W = 600
H = 600
MAX_ITER = 50
inside = 0
total = 0
for y in range(H):
    ci = 2.0 * y / H - 1.0
    for x in range(W):
        cr = 2.0 * x / W - 1.5
        zr = zi = tr = ti = 0.0
        i = 0
        while i < MAX_ITER and tr + ti <= 4.0:
            zi = 2.0 * zr * zi + ci
            zr = tr - ti + cr
            tr = zr * zr
            ti = zi * zi
            i += 1
        total += i
        if i == MAX_ITER:
            inside += 1
print(inside * 100000000 + total)
