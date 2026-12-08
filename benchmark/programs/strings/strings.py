ROUNDS = 15000
seed = 42
total = 0
for r in range(ROUNDS):
    parts = []
    for i in range(200):
        seed = seed * 48271 % 2147483647
        parts.append("w" + str(seed % 1000))
    s = ",".join(parts)
    total += len(s)
    s2 = s.replace("w1", "X")
    total += len(s2)
    pieces = s2.split(",")
    total += len(pieces)
    total += s2.find("X5")
    acc = ""
    for p in pieces:
        if len(p) > 2:
            acc += p
    total += len(acc)
    nines = 0
    length = len(acc)
    for j in range(length):
        if acc[j] == "9":
            nines += 1
    total += nines
print(total)
