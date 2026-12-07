package sisco.ass02.gui;

import sisco.ass02.common.BodyView;
import sisco.ass02.common.SimulationController;
import sisco.ass02.common.SimulationEngine;
import sisco.ass02.common.SimulationListener;
import sisco.ass02.common.SimulationState;

import java.util.ArrayList;
import java.util.List;

/**
 * Controller (monitor): i comandi arrivano dall'EDT, cambiano lo stato sotto lock e
 * svegliano il thread della simulazione, che è l'unico a chiamare engine.step().
 */
public class DefaultSimulationController implements SimulationController {

    private static final int LOG_EVERY = 100;

    private final SimulationEngine engine;
    private final SimulationListener listener;
    private final Object lock = new Object();

    private volatile SimulationState state = SimulationState.IDLE;   // volatile: getState() è senza lock
    private boolean stepRequested;
    private long stepNumber;   // usato solo dal thread della simulazione

    // la GUI non vede le modifiche degli step successivi
    private record BodySnapshot(double x, double y, double vx, double vy, double mass) implements BodyView {
        static BodySnapshot of(BodyView b) {
            return new BodySnapshot(b.getX(), b.getY(), b.getVx(), b.getVy(), b.getMass());
        }

        @Override public double getX() { return x; }
        @Override public double getY() { return y; }
        @Override public double getVx() { return vx; }
        @Override public double getVy() { return vy; }
        @Override public double getMass() { return mass; }
    }

    public DefaultSimulationController(SimulationEngine engine, SimulationListener listener) {
        this.engine = engine;
        this.listener = listener;
    }

    @Override
    public void start() {
        synchronized (lock) {
            if (state == SimulationState.IDLE) {
                log("START: la simulazione parte e va avanti da sola");
                state = SimulationState.RUNNING;
                startLoopThread();
            } else if (state == SimulationState.PAUSED) {
                log("START: riprendo dallo step " + stepNumber);
                state = SimulationState.RUNNING;
                lock.notifyAll();
            }
        }
    }

    @Override
    public void pause() {
        synchronized (lock) {
            if (state == SimulationState.RUNNING) {
                log("PAUSE: sospendo la simulazione");
                state = SimulationState.PAUSED;
            }
        }
    }

    @Override
    public void stepOnce() {
        synchronized (lock) {
            if (state == SimulationState.IDLE) {
                // primo comando: il thread parte già in pausa e fa solo lo step richiesto
                state = SimulationState.PAUSED;
                startLoopThread();
            }
            if (state == SimulationState.PAUSED) {
                log("STEP: richiesto un singolo step");
                stepRequested = true;
                lock.notifyAll();
            }
        }
    }

    @Override
    public void stop() {
        synchronized (lock) {
            if (state == SimulationState.IDLE) {
                // il loop non è mai partito: nessuno step in corso, libero io le risorse
                engine.shutdown();
            }
            if (state != SimulationState.STOPPED) {
                log("STOP: fermo la simulazione");
            }
            state = SimulationState.STOPPED;
            lock.notifyAll();
        }
    }

    @Override
    public SimulationState getState() {
        return state;
    }

    private void startLoopThread() {
        new Thread(this::runLoop, "simulation-loop-thread").start();
    }

    private void runLoop() {
        log("thread della simulazione partito");
        try {
            while (waitForNextStep()) {
                engine.step();   // fuori dal lock: l'EDT può sempre dare comandi
                stepNumber++;
                logProgress();
                listener.onStepCompleted(createSnapshot(engine.getBodies()), engine.getVirtualTime(), stepNumber);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (lock) {
                state = SimulationState.STOPPED;
            }
            // shutdown dal thread del loop, mai dall'EDT mentre uno step è in corso
            engine.shutdown();
            log("simulazione terminata dopo " + stepNumber + " step, motore spento");
        }
    }

    // in pausa stampo ogni step, quando corre da sola uno ogni LOG_EVERY
    private void logProgress() {
        if (state == SimulationState.PAUSED || stepNumber % LOG_EVERY == 0) {
            log(String.format("step %d completato, vt = %.2f", stepNumber, engine.getVirtualTime()));
        }
    }

    // il nome del thread fa vedere chi sta facendo cosa (EDT o thread della simulazione)
    private static void log(String msg) {
        System.out.println("[" + Thread.currentThread().getName() + "] " + msg);
    }

    // aspetto che ci sia uno step da fare; false se la simulazione è stata fermata
    private boolean waitForNextStep() throws InterruptedException {
        synchronized (lock) {
            if (state == SimulationState.PAUSED && !stepRequested) {
                log("in pausa allo step " + stepNumber + ", aspetto un comando");
            }
            while (state == SimulationState.PAUSED && !stepRequested) {
                lock.wait();
            }
            stepRequested = false;
            return state != SimulationState.STOPPED;
        }
    }

    private List<BodyView> createSnapshot(List<? extends BodyView> bodies) {
        List<BodyView> copy = new ArrayList<>(bodies.size());
        for (BodyView b : bodies) {
            copy.add(BodySnapshot.of(b));
        }
        return List.copyOf(copy);
    }
}
