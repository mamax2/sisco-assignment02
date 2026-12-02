package sisco.ass02.bench;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import sisco.ass02.common.SimulationConfig;
import sisco.ass02.mt.MultiThreadedEngine;
import sisco.ass02.n_body_seq.Body;
import sisco.ass02.n_body_seq.NBodySimulation;

/**
 * Tempi della versione multithread (platform threads) confrontati con il sequenziale.
 *
 * Per ogni N misura il sequenziale e MultiThreadedEngine con diversi numeri di thread.
 * Stampa un CSV: N,threads,ms,speedup,efficiency
 *   speedup    S = T_seq / T_thread
 *   efficiency E = S / threads
 * (threads = 0 indica il sequenziale)
 */
public class BenchmarkMT {

	static final int[] N_BODIES = { 500, 1000, 2000, 5000 };
	static final int[] N_THREADS = { 1, 2, 4, 6, 8, 10, 12, 16 };
	static final int M_STEPS = 50;
	static final int REPETITIONS = 3;

	public static void main(String[] args) throws Exception {
		System.out.println("# cores disponibili: " + Runtime.getRuntime().availableProcessors()
				+ ", M = " + M_STEPS + ", dt = " + SimulationConfig.DEFAULT_DT);
		System.out.println("N,threads,ms,speedup,efficiency");

		for (int n : N_BODIES) {
			// sequenziale (con un giro di warm-up per il JIT)
			runSequential(n);
			long[] times = new long[REPETITIONS];
			List<Body> expected = null;
			for (int r = 0; r < REPETITIONS; r++) {
				long t0 = System.nanoTime();
				expected = runSequential(n);
				times[r] = System.nanoTime() - t0;
			}
			double seqMs = median(times);
			System.out.printf(Locale.ROOT, "%d,0,%.1f,1.00,1.00%n", n, seqMs);

			// multithread
			for (int t : N_THREADS) {
				runThreads(n, t);   // warm-up
				for (int r = 0; r < REPETITIONS; r++) {
					long t0 = System.nanoTime();
					List<Body> result = runThreads(n, t);
					times[r] = System.nanoTime() - t0;
					if (!sameState(expected, result)) {
						throw new IllegalStateException("result differs from sequential: N=" + n + " threads=" + t);
					}
				}
				double ms = median(times);
				double speedup = seqMs / ms;
				System.out.printf(Locale.ROOT, "%d,%d,%.1f,%.2f,%.2f%n", n, t, ms, speedup, speedup / t);
			}
		}
	}

	static List<Body> runSequential(int n) {
		NBodySimulation sim = new NBodySimulation();
		sim.initRandom(n, SimulationConfig.DEFAULT_SEED);
		sim.execute(M_STEPS);
		return sim.getBodies();
	}

	static List<Body> runThreads(int n, int nThreads) throws InterruptedException {
		NBodySimulation init = new NBodySimulation();
		init.initRandom(n, SimulationConfig.DEFAULT_SEED);
		List<Body> bodies = init.getBodies();
		MultiThreadedEngine engine = new MultiThreadedEngine(bodies, SimulationConfig.DEFAULT_DT, nThreads);
		engine.runSteps(M_STEPS);
		engine.shutdown();
		return bodies;
	}

	static boolean sameState(List<Body> a, List<Body> b) {
		for (int i = 0; i < a.size(); i++) {
			if (a.get(i).getX() != b.get(i).getX() || a.get(i).getY() != b.get(i).getY()) {
				return false;
			}
		}
		return true;
	}

	static double median(long[] nanos) {
		long[] s = nanos.clone();
		Arrays.sort(s);
		return s[s.length / 2] / 1_000_000.0;
	}
}
