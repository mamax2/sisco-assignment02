package sisco.jpf;

/**
 * Versione semplificata di MultiThreadedEngine per JPF.
 *
 * - corpi come array di double (niente P2d/V2d), pochi corpi, pochi step
 * - stessa BarrierImpl e stesso protocollo START / MID / END della versione vera
 * - i worker fanno un numero fisso di step (niente interrupt), poi terminano
 * - alla fine il risultato viene confrontato con il calcolo sequenziale:
 *   se è diverso viene lanciato un AssertionError, che JPF segnala come errore
 *
 * Con l'argomento "nomid" si toglie la barriera MID: JPF deve trovare la race.
 */
public class TestNBodyMT {

	static final int N_BODIES = 2;
	static final int N_WORKERS = 2;
	static final int N_STEPS = 1;
	static final double DT = 0.01;
	static final double G = 0.001;

	/* stato dei corpi (condiviso tra i thread) */
	static double[] x, y, vx, vy, m;

	static boolean useMid = true;

	/* --- barriera: copia identica di sisco.ass02.mt.BarrierImpl --- */

	static class BarrierImpl {
		private final int nParticipants;
		private int nArrived;
		private int generation;

		BarrierImpl(int nParticipants) {
			this.nParticipants = nParticipants;
			this.nArrived = 0;
			this.generation = 0;
		}

		synchronized void hitAndWaitAll() throws InterruptedException {
			int myGen = generation;
			nArrived++;
			if (nArrived == nParticipants) {
				nArrived = 0;
				generation++;
				notifyAll();
			} else {
				while (myGen == generation) {
					wait();
				}
			}
		}
	}

	/* --- fisica semplificata --- */

	static void init() {
		x  = new double[] { -0.3, 0.3 };
		y  = new double[] {  0.0, 0.1 };
		vx = new double[] {  0.0, 0.0 };
		vy = new double[] {  0.0, 0.0 };
		m  = new double[] {  1.0, 2.0 };
	}

	/* fase 1 per il corpo i: legge le posizioni di tutti, scrive solo vx[i], vy[i] */
	static void updateVelocity(int i) {
		double fx = 0, fy = 0;
		for (int j = 0; j < N_BODIES; j++) {
			if (j != i) {
				double dx = x[j] - x[i];
				double dy = y[j] - y[i];
				double dist = Math.sqrt(dx * dx + dy * dy);
				double f = m[j] * G / (dist * dist * dist);
				fx += dx * f;
				fy += dy * f;
			}
		}
		vx[i] += fx / m[i] * DT;
		vy[i] += fy / m[i] * DT;
	}

	/* fase 2 per il corpo i: scrive solo x[i], y[i] */
	static void updatePos(int i) {
		x[i] += vx[i] * DT;
		y[i] += vy[i] * DT;
	}

	/* --- worker: aggiorna i corpi in [from, to) --- */

	static class Worker extends Thread {
		private final int from, to;
		private final BarrierImpl barrier;

		Worker(int from, int to, BarrierImpl barrier) {
			this.from = from;
			this.to = to;
			this.barrier = barrier;
		}

		public void run() {
			try {
				for (int s = 0; s < N_STEPS; s++) {
					barrier.hitAndWaitAll();                 // START
					for (int i = from; i < to; i++) {
						updateVelocity(i);
					}
					if (useMid) {
						barrier.hitAndWaitAll();             // MID
					}
					for (int i = from; i < to; i++) {
						updatePos(i);
					}
					barrier.hitAndWaitAll();                 // END
				}
			} catch (InterruptedException ex) {
			}
		}
	}

	public static void main(String[] args) throws Exception {
		useMid = !(args.length > 0 && args[0].equals("nomid"));

		/* risultato atteso: versione sequenziale */
		init();
		for (int s = 0; s < N_STEPS; s++) {
			for (int i = 0; i < N_BODIES; i++) {
				updateVelocity(i);
			}
			for (int i = 0; i < N_BODIES; i++) {
				updatePos(i);
			}
		}
		double[] expX = x.clone();
		double[] expY = y.clone();

		/* versione concorrente: il main fa da master */
		init();
		BarrierImpl barrier = new BarrierImpl(N_WORKERS + 1);
		Worker[] workers = new Worker[N_WORKERS];
		int chunk = N_BODIES / N_WORKERS;
		for (int k = 0; k < N_WORKERS; k++) {
			int from = k * chunk;
			int to = (k == N_WORKERS - 1) ? N_BODIES : from + chunk;
			workers[k] = new Worker(from, to, barrier);
			workers[k].start();
		}
		for (int s = 0; s < N_STEPS; s++) {
			barrier.hitAndWaitAll();                         // START
			if (useMid) {
				barrier.hitAndWaitAll();                     // MID
			}
			barrier.hitAndWaitAll();                         // END
		}
		for (Worker w : workers) {
			w.join();
		}

		/* proprietà: stesso risultato del sequenziale */
		for (int i = 0; i < N_BODIES; i++) {
			if (x[i] != expX[i] || y[i] != expY[i]) {
				throw new AssertionError("body " + i + " differs from the sequential result");
			}
		}
		System.out.println("ok: same result as the sequential version");
	}
}
