//fede
package sisco.ass02.gui;

import sisco.ass02.common.BodyView;
import sisco.ass02.common.SimulationController;
import sisco.ass02.common.SimulationEngine;
import sisco.ass02.common.SimulationListener;
import sisco.ass02.common.SimulationState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class DefaultSimulationController implements SimulationController {

    private final SimulationEngine engine;
    private final SimulationListener listener;
    private final Object lock = new Object();

    private volatile SimulationState state = SimulationState.IDLE;
    private boolean stepRequested = false;
    private long stepNumber = 0;
    private Thread workerThread;

    /**
     * Snapshot immutabile di un singolo corpo per isolare la GUI
     * dalle mutazioni interne del motore negli step successivi.
     */
    private record BodySnapshot(double x, double y, double vx, double vy, double mass) implements BodyView {
        static BodySnapshot from(BodyView b) {
            return new BodySnapshot(b.getX(), b.getY(), b.getVx(), b.getVy(), b.getMass());
        }

        @Override
        public double getX() {
            return x;
        }

        @Override
        public double getY() {
            return y;
        }

        @Override
        public double getVx() {
            return vx;
        }

        @Override
        public double getVy() {
            return vy;
        }

        @Override
        public double getMass() {
            return mass;
        }
    }

    public DefaultSimulationController(SimulationEngine engine, SimulationListener listener) {
        this.engine = Objects.requireNonNull(engine);
        this.listener = Objects.requireNonNull(listener);
    }

    @Override
    public void start() {
        synchronized (lock) {
            if (state == SimulationState.STOPPED) {
                return;
            }
            if (workerThread == null) {
                state = SimulationState.RUNNING;
                workerThread = new Thread(this::runLoop, "simulation-loop-thread");
                workerThread.start();
            } else {
                state = SimulationState.RUNNING;
                lock.notifyAll();
            }
        }
    }

    @Override
    public void pause() {
        synchronized (lock) {
            if (state == SimulationState.RUNNING) {
                state = SimulationState.PAUSED;
                lock.notifyAll();
            }
        }
    }

    @Override
    public void resume() {
        synchronized (lock) {
            if (state == SimulationState.PAUSED) {
                state = SimulationState.RUNNING;
                lock.notifyAll();
            }
        }
    }

    @Override
    public void stepOnce() {
        synchronized (lock) {
            if (state == SimulationState.STOPPED || state == SimulationState.RUNNING) {
                return;
            }
            // Se il thread del loop non è ancora stato creato (es. click su Step da IDLE),
            // lo avviamo in stato PAUSED cosi' esegue solo lo step richiesto e poi attende.
            if (workerThread == null) {
                state = SimulationState.PAUSED;
                workerThread = new Thread(this::runLoop, "simulation-loop-thread");
                workerThread.start();
            }
            stepRequested = true;
            lock.notifyAll();
        }
    }

    @Override
    public void stop() {
        synchronized (lock) {
            if (state == SimulationState.STOPPED) {
                return;
            }
            state = SimulationState.STOPPED;
            stepRequested = false;
            lock.notifyAll();
        }
    }

    @Override
    public SimulationState getState() {
        return state;
    }

    private void runLoop() {
        try {
            while (true) {
                boolean shouldExecuteStep = false;
                boolean wasSingleStep = false;

                synchronized (lock) {
                    while (state != SimulationState.STOPPED
                            && state != SimulationState.RUNNING
                            && !stepRequested) {
                        lock.wait();
                    }

                    if (state == SimulationState.STOPPED) {
                        break;
                    }

                    if (state == SimulationState.RUNNING) {
                        shouldExecuteStep = true;
                    } else if (stepRequested) {
                        shouldExecuteStep = true;
                        wasSingleStep = true;
                        stepRequested = false;
                    }
                }

                if (shouldExecuteStep) {
                    engine.step();

                    long completedStep;
                    List<BodyView> snapshot;
                    synchronized (lock) {
                        stepNumber++;
                        completedStep = stepNumber;
                        snapshot = createSnapshot(engine.getBodies());

                        // Se era uno step singolo mentre eravamo in PAUSED (o IDLE),
                        // restiamo in PAUSED in attesa del prossimo comando.
                        if (wasSingleStep && state != SimulationState.RUNNING && state != SimulationState.STOPPED) {
                            state = SimulationState.PAUSED;
                        }
                    }

                    listener.onStepCompleted(snapshot, engine.getVirtualTime(), completedStep);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            synchronized (lock) {
                state = SimulationState.STOPPED;
            }
        } finally {
            // engine.shutdown() viene chiamato dal thread del loop all'uscita,
            // mai dall'EDT mentre uno step potrebbe essere in esecuzione.
            engine.shutdown();
        }
    }

    private List<BodyView> createSnapshot(List<? extends BodyView> currentBodies) {
        List<BodyView> copy = new ArrayList<>(currentBodies.size());
        for (BodyView b : currentBodies) {
            copy.add(BodySnapshot.from(b));
        }
        return Collections.unmodifiableList(copy);
    }
}