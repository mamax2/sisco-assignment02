package sisco.ass02.bench;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

import sisco.ass02.common.SimulationConfig;
import sisco.ass02.common.SimulationEngine;
import sisco.ass02.common.n_body_seq.Body;
import sisco.ass02.common.n_body_seq.NBodySimulation;
import sisco.ass02.exec.ExecutorEngine;
import sisco.ass02.mt.MultiThreadedEngine;

/**
 * Tempi delle due versioni concorrenti (multithread ed Executor) confrontati con il sequenziale,
 * al variare del numero di corpi N e del numero di thread.
 *
 * Stampa un CSV: version,N,threads,ms,speedup,efficiency
 *   speedup    S = T_seq / T_thread
 *   efficiency E = S / threads
 */
public class BenchmarkMain {

	static final int[] N_BODIES = { 500, 1000, 2000, 5000 };
	static final int[] N_THREADS = { 1, 2, 4, 6, 8, 10, 12, 16 };
	static final int M_STEPS = 50;
	static final int REPETITIONS = 3;

	interface Run {
		void run() throws InterruptedException;
	}

	public static void main(String[] args) throws InterruptedException {
		System.out.println("# cores disponibili: " + Runtime.getRuntime().availableProcessors()
				+ ", M = " + M_STEPS + ", dt = " + SimulationConfig.DEFAULT_DT);
		System.out.println("version,N,threads,ms,speedup,efficiency");

		for (int n : N_BODIES) {
			log("N = " + n + ": sequenziale");
			double seqMs = measure(() -> runSequential(n));
			print("seq", n, 0, seqMs, seqMs);

			for (int t : N_THREADS) {
				int nThreads = t;
				log("N = " + n + ": multithread ed executor con " + t + " thread");
				print("mt", n, t, measure(() -> runEngine(n, (bodies, dt) ->
						new MultiThreadedEngine(bodies, dt, nThreads))), seqMs);
				print("exec", n, t, measure(() -> runEngine(n, (bodies, dt) ->
						new ExecutorEngine(bodies, dt, nThreads))), seqMs);
			}
		}
		log("finito");
	}

	// avanzamento su System.err, così il CSV su System.out resta pulito
	static void log(String msg) {
		System.err.println("[bench] " + msg);
	}

	// un giro di warm-up per il JIT, poi la mediana di REPETITIONS esecuzioni (in ms)
	static double measure(Run run) throws InterruptedException {
		run.run();
		long[] times = new long[REPETITIONS];
		for (int r = 0; r < REPETITIONS; r++) {
			long t0 = System.nanoTime();
			run.run();
			times[r] = System.nanoTime() - t0;
		}
		Arrays.sort(times);
		return times[REPETITIONS / 2] / 1_000_000.0;
	}

	static void runSequential(int n) {
		NBodySimulation sim = new NBodySimulation();
		sim.initRandom(n, SimulationConfig.DEFAULT_SEED);
		sim.execute(M_STEPS);
	}

	static void runEngine(int n, BiFunction<List<Body>, Double, SimulationEngine> newEngine)
			throws InterruptedException {
		NBodySimulation init = new NBodySimulation();
		init.initRandom(n, SimulationConfig.DEFAULT_SEED);
		SimulationEngine engine = newEngine.apply(init.getBodies(), SimulationConfig.DEFAULT_DT);
		engine.runSteps(M_STEPS);
		engine.shutdown();
	}

	static void print(String version, int n, int threads, double ms, double seqMs) {
		double speedup = seqMs / ms;
		double efficiency = threads == 0 ? 1.0 : speedup / threads;
		System.out.printf(Locale.ROOT, "%s,%d,%d,%.1f,%.2f,%.2f%n", version, n, threads, ms, speedup, efficiency);
	}
}
