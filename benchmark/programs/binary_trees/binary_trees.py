def make(d):
    if d == 0:
        return (None, None)
    return (make(d - 1), make(d - 1))


def check(n):
    if n[0] is None:
        return 1
    return 1 + check(n[0]) + check(n[1])


min_depth, max_depth = 4, 16
total = check(make(max_depth + 1))
long_lived = make(max_depth)
for d in range(min_depth, max_depth + 1, 2):
    iterations = 1 << (max_depth - d + min_depth)
    c = 0
    for i in range(iterations):
        c += check(make(d))
    total += c
total += check(long_lived)
print(total)
