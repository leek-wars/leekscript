#include <cstdio>
#include <cmath>
#include <chrono>
#include <cstdlib>
#include <vector>

const double PI = 3.141592653589793;
const double SOLAR_MASS = 4 * PI * PI;
const double DAYS_PER_YEAR = 365.24;
const int N = 5;

const double xs0[N] = {0.0, 4.84143144246472090e+00, 8.34336671824457987e+00, 1.28943695621391310e+01, 1.53796971148509165e+01};
const double ys0[N] = {0.0, -1.16032004402742839e+00, 4.12479856412430479e+00, -1.51111514016986312e+01, -2.59193146099879641e+01};
const double zs0[N] = {0.0, -1.03622044471123109e-01, -4.03523417114321381e-01, -2.23307578892655734e-01, 1.79258772950371181e-01};
const double vxs0[N] = {0.0, 1.66007664274403694e-03 * DAYS_PER_YEAR, -2.76742510726862411e-03 * DAYS_PER_YEAR, 2.96460137564761618e-03 * DAYS_PER_YEAR, 2.68067772490389322e-03 * DAYS_PER_YEAR};
const double vys0[N] = {0.0, 7.69901118419740425e-03 * DAYS_PER_YEAR, 4.99852801234917238e-03 * DAYS_PER_YEAR, 2.37847173959480950e-03 * DAYS_PER_YEAR, 1.62824170038242295e-03 * DAYS_PER_YEAR};
const double vzs0[N] = {0.0, -6.90460016972063023e-05 * DAYS_PER_YEAR, 2.30417297573763929e-05 * DAYS_PER_YEAR, -2.96589568540237556e-05 * DAYS_PER_YEAR, -9.51592254519715870e-05 * DAYS_PER_YEAR};
double xs[N], ys[N], zs[N], vxs[N], vys[N], vzs[N];
double masses[N] = {SOLAR_MASS, 9.54791938424326609e-04 * SOLAR_MASS, 2.85885980666130812e-04 * SOLAR_MASS, 4.36624404335156298e-05 * SOLAR_MASS, 5.15138902046611451e-05 * SOLAR_MASS};

void offsetMomentum() {
	double px = 0.0, py = 0.0, pz = 0.0;
	for (int i = 0; i < N; i++) {
		px += vxs[i] * masses[i];
		py += vys[i] * masses[i];
		pz += vzs[i] * masses[i];
	}
	vxs[0] = -px / SOLAR_MASS;
	vys[0] = -py / SOLAR_MASS;
	vzs[0] = -pz / SOLAR_MASS;
}

double energy() {
	double e = 0.0;
	for (int i = 0; i < N; i++) {
		e += 0.5 * masses[i] * (vxs[i] * vxs[i] + vys[i] * vys[i] + vzs[i] * vzs[i]);
		for (int j = i + 1; j < N; j++) {
			double dx = xs[i] - xs[j];
			double dy = ys[i] - ys[j];
			double dz = zs[i] - zs[j];
			e -= masses[i] * masses[j] / std::sqrt(dx * dx + dy * dy + dz * dz);
		}
	}
	return e;
}

void advance(double dt) {
	for (int i = 0; i < N; i++) {
		for (int j = i + 1; j < N; j++) {
			double dx = xs[i] - xs[j];
			double dy = ys[i] - ys[j];
			double dz = zs[i] - zs[j];
			double d2 = dx * dx + dy * dy + dz * dz;
			double mag = dt / (d2 * std::sqrt(d2));
			double mi = masses[i] * mag;
			double mj = masses[j] * mag;
			vxs[i] -= dx * mj;
			vys[i] -= dy * mj;
			vzs[i] -= dz * mj;
			vxs[j] += dx * mi;
			vys[j] += dy * mi;
			vzs[j] += dz * mi;
		}
	}
	for (int i = 0; i < N; i++) {
		xs[i] += dt * vxs[i];
		ys[i] += dt * vys[i];
		zs[i] += dt * vzs[i];
	}
}

long long run() {
	for (int i = 0; i < N; i++) {
		xs[i] = xs0[i];
		ys[i] = ys0[i];
		zs[i] = zs0[i];
		vxs[i] = vxs0[i];
		vys[i] = vys0[i];
		vzs[i] = vzs0[i];
	}
	offsetMomentum();
	for (int s = 0; s < 500000; s++) {
		advance(0.01);
	}
	double e1 = energy();
	return (long long) std::floor(-e1 * 1e12);
}

// Lanceur du banc : LSBENCH_RUNS appels de run() dans le même processus, chacun chronométré (temps en ns sur stderr)
int main() {
	const char* env = std::getenv("LSBENCH_RUNS");
	long runs = env && *env ? std::strtol(env, nullptr, 10) : 1;
	if (runs < 1) runs = 1;
	// run est appelée à travers un pointeur volatile : le compilateur ne peut pas réutiliser le résultat d'un appel précédent
	decltype(run()) (* volatile call)() = run;
	std::vector<long long> times;
	long long result = 0;
	for (long i = 0; i < runs; i++) {
		auto t0 = std::chrono::steady_clock::now();
		long long r = (long long) call();
		times.push_back(std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now() - t0).count());
		if (i == 0) {
			result = r;
		} else if (r != result) {
			std::fprintf(stderr, "résultat différent à l'appel %ld : %lld au lieu de %lld\n", i + 1, r, result);
			return 1;
		}
	}
	std::printf("%lld\n", result);
	std::fprintf(stderr, "{\"times_ns\":[");
	for (size_t i = 0; i < times.size(); i++) std::fprintf(stderr, i ? ",%lld" : "%lld", times[i]);
	std::fprintf(stderr, "]}\n");
	return 0;
}
