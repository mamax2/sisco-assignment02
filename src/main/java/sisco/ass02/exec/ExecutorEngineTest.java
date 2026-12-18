//fede
package sisco.ass02.exec;

import sisco.ass02.common.BodyView;
import sisco.ass02.common.SimulationConfig;
import sisco.ass02.common.SimulationState;
import sisco.ass02.gui.DefaultSimulationController;
import sisco.ass02.n_body_seq.Body;
import sisco.ass02.n_body_seq.NBodySimulation;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class ExecutorEngineTest {

    private static final double EPSILON = 1e-12;

    public static void main(String[] args) throws Exception {
        boolean testEngineOk = testNumericalMatchWithSequential();
        boolean testControllerOk = testControllerLifecycle();

        System.out.println("=========================================");
        if (testEngineOk && testControllerOk) {
            System.out.println("TUTTO OK! Motore e Controller funzionano correttamente.");
        } else {
            System.out.println("ATTENZIONE: c'e' qualche problema nei test sopra.");
        }
        System.out.println("=========================================");
    }

    /**
     * Confronta ExecutorEngine con NBodySimulation sugli stessi corpi iniziali e stessi step.
     */
    private static boolean testNumericalMatchWithSequential() throws InterruptedException {
        int n = SimulationConfig.DEFAULT_BODIES;
        int steps = SimulationConfig.DEFAULT_STEPS;
        double dt = SimulationConfig.DEFAULT_DT;
        long seed = SimulationConfig.DEFAULT_SEED;

        // 1. Esecuzione sequenziale di riferimento
        NBodySimulation seqSim = new NBodySimulation();
        seqSim.initRandom(n, seed);
        seqSim.execute(steps);
        List<Body> seqBodies = seqSim.getBodies();

        // 2. Esecuzione parallela con ExecutorEngine
        NBodySimulation parallelInit = new NBodySimulation();
        parallelInit.initRandom(n, seed);
        ExecutorEngine execEngine = new ExecutorEngine(
                parallelInit.getBodies(),
                dt,
                SimulationConfig.DEFAULT_THREADS
        );
        execEngine.runSteps(steps);
        List<? extends BodyView> execBodies = execEngine.getBodies();
        double finalVt = execEngine.getVirtualTime();
        execEngine.shutdown();

        // 3. Verifica tempo virtuale
        double expectedVt = steps * dt;
        if (Math.abs(finalVt - expectedVt) > EPSILON) {
            System.out.printf("[FAIL] VirtualTime diverso: atteso %.6f, ottenuto %.6f%n", expectedVt, finalVt);
            return false;
        }

        // 4. Verifica posizione e velocita' di ogni corpo
        double maxDiff = 0.0;
        for (int i = 0; i < n; i++) {
            Body bSeq = seqBodies.get(i);
            BodyView bExec = execBodies.get(i);

            double dx = Math.abs(bSeq.getX() - bExec.getX());
            double dy = Math.abs(bSeq.getY() - bExec.getY());
            double dvx = Math.abs(bSeq.getVx() - bExec.getVx());
            double dvy = Math.abs(bSeq.getVy() - bExec.getVy());

            maxDiff = Math.max(maxDiff, Math.max(Math.max(dx, dy), Math.max(dvx, dvy)));

            if (dx > EPSILON || dy > EPSILON || dvx > EPSILON || dvy > EPSILON) {
                System.out.printf("[FAIL] Corpo %d diverso! diffX=%.3e, diffY=%.3e%n", i, dx, dy);
                return false;
            }
        }

        System.out.printf("[OK] Confronto numerico con NBodySimulation superato (diff massima: %.3e)%n", maxDiff);
        return true;
    }

    /**
     * Verifica transizioni di stato: IDLE -> RUNNING -> PAUSED -> STEP -> STOPPED.
     */
    private static boolean testControllerLifecycle() throws InterruptedException {
        NBodySimulation init = new NBodySimulation();
        init.initRandom(20, SimulationConfig.DEFAULT_SEED);

        ExecutorEngine engine = new ExecutorEngine(init.getBodies(), SimulationConfig.DEFAULT_DT, 2);
        AtomicLong lastStep = new AtomicLong(0);

        DefaultSimulationController controller = new DefaultSimulationController(
                engine,
                (bodies, vt, stepNumber) -> lastStep.set(stepNumber)
        );

        if (controller.getState() != SimulationState.IDLE) {
            System.out.println("[FAIL] Stato iniziale non e' IDLE");
            return false;
        }

        controller.start();
        Thread.sleep(50);
        if (controller.getState() != SimulationState.RUNNING || lastStep.get() == 0) {
            System.out.println("[FAIL] Avvio con start() non riuscito");
            return false;
        }

        controller.pause();
        Thread.sleep(30);
        if (controller.getState() != SimulationState.PAUSED) {
            System.out.println("[FAIL] Pausa non riuscita");
            return false;
        }

        long stepBeforeSingle = lastStep.get();
        controller.stepOnce();
        Thread.sleep(30);
        if (lastStep.get() != stepBeforeSingle + 1 || controller.getState() != SimulationState.PAUSED) {
            System.out.println("[FAIL] stepOnce() non ha eseguito esattamente 1 step");
            return false;
        }

        controller.stop();
        Thread.sleep(30);
        if (controller.getState() != SimulationState.STOPPED) {
            System.out.println("[FAIL] Stop non riuscito");
            return false;
        }

        // Dopo stop(), start() non deve riavviare un motore gia' chiuso
        controller.start();
        if (controller.getState() != SimulationState.STOPPED) {
            System.out.println("[FAIL] Dopo stop(), start() ha cambiato stato invece di restare STOPPED");
            return false;
        }

        System.out.println("[OK] Ciclo di vita Controller (IDLE -> RUNNING -> PAUSED -> STEP -> STOPPED) superato");
        return true;
    }
}