import math


class Vec2:
    __slots__ = ('x', 'y')

    def __init__(self, x, y):
        self.x = x
        self.y = y

    def add(self, o):
        return Vec2(self.x + o.x, self.y + o.y)

    def scale(self, k):
        return Vec2(self.x * k, self.y * k)

    def length(self):
        return math.sqrt(self.x * self.x + self.y * self.y)


n, steps = 1000, 3000
seed = 42
positions, velocities = [], []
for i in range(n):
    positions.append(Vec2(i % 10, i // 10))
    seed = seed * 48271 % 2147483647
    vx = (seed % 2001 - 1000) / 1000
    seed = seed * 48271 % 2147483647
    vy = (seed % 2001 - 1000) / 1000
    velocities.append(Vec2(vx, vy))
for s in range(steps):
    for i in range(n):
        positions[i] = positions[i].add(velocities[i].scale(0.5))
        if positions[i].length() > 100:
            velocities[i] = velocities[i].scale(-1)
total = 0.0
for i in range(n):
    total += positions[i].length()
print(math.floor(total * 1000))
