import sys

sys.setrecursionlimit(10000)


def quicksort(a, lo, hi):
    i = lo
    j = hi
    p = a[(lo + hi) // 2]
    while i <= j:
        while a[i] < p:
            i += 1
        while a[j] > p:
            j -= 1
        if i <= j:
            t = a[i]
            a[i] = a[j]
            a[j] = t
            i += 1
            j -= 1
    if lo < j:
        quicksort(a, lo, j)
    if i < hi:
        quicksort(a, i, hi)


def main(n):
    a = []
    seed = 42
    for _ in range(n):
        seed = seed * 48271 % 2147483647
        a.append(seed)
    quicksort(a, 0, n - 1)
    s = 0
    for k in range(n):
        s = (s * 31 + a[k]) % 1000000007
    return s


print(main(1000000))
