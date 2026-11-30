//fede
package sisco.ass02.exec;

import sisco.ass02.common.BodyView;
import sisco.ass02.common.SimulationEngine;
import sisco.ass02.n_body_seq.Body;
import sisco.ass02.n_body_seq.NBodySimulation;
import sisco.ass02.n_body_seq.V2d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class ExecutorEngine implements SimulationEngine {

    private final List<Body> bodies;
    private final double dt;
    private final int numThreads;
    private final ExecutorService executor;
    private double virtualTime;

    /**
     * Stessa firma di MultiThreadedEngine: i corpi arrivano gia' creati
     * (NBodySimulation.initRandom(n, seed) + getBodies()), cosi' entrambi i motori
     * partono dagli stessi dati.
     */
    public ExecutorEngine(List<Body> bodies, double dt, int numThreads) {
        this.bodies = bodies;
        this.dt = dt;
        this.numThreads = Math.max(1, numThreads);
        this.executor = Executors.newFixedThreadPool(this.numThreads);
        this.virtualTime = 0.0;
    }

    @Override
    public void step() throws InterruptedException {
        int n = bodies.size();
        if (n == 0) {
            virtualTime += dt;
            return;
        }

        // Fase 1: calcoliamo forze, accelerazioni e nuove velocita' in parallelo.
        // Tutti i task leggono le posizioni dello step corrente senza modificarle.
        List<Callable<Void>> velocityTasks = createVelocityTasks(n);
        List<Future<Void>> futures;
        try {
            futures = executor.invokeAll(velocityTasks);
        } catch (InterruptedException e) {
            // Se il thread chiamante viene interrotto durante l'attesa, rilanciamo
            Thread.currentThread().interrupt();
            throw e;
        }

        // Verifichiamo che nessun task sia fallito con un'eccezione
        for (Future<Void> future : futures) {
            try {
                future.get();
            } catch (ExecutionException e) {
                // Cancelliamo gli altri task ancora in esecuzione/coda per pulizia
                cancelRemaining(futures);
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException re) {
                    throw re;
                }
                throw new IllegalStateException("Errore durante il calcolo dello step N-Body", cause);
            }
        }

        // Fase 2: tutte le velocita' dello step corrente sono aggiornate.
        // Ora possiamo aggiornare le posizioni di tutti i corpi in sicurezza
        // e far avanzare il tempo virtuale.
        for (int i = 0; i < n; i++) {
            bodies.get(i).updatePos(dt);
        }

        virtualTime += dt;
    }

    /**
     * Suddivide i corpi in blocchi contigui per ridurre l'overhead di scheduling
     * rispetto alla creazione di un task per ogni singolo corpo.
     */
    private List<Callable<Void>> createVelocityTasks(int numBodies) {
        int tasksCount = Math.min(numThreads, numBodies);
        int baseChunkSize = numBodies / tasksCount;
        int remainder = numBodies % tasksCount;

        List<Callable<Void>> tasks = new ArrayList<>(tasksCount);
        int start = 0;

        for (int t = 0; t < tasksCount; t++) {
            // I primi 'remainder' task ricevono un corpo in piu' per bilanciare il carico
            int end = start + baseChunkSize + (t < remainder ? 1 : 0);
            final int fromIndex = start;
            final int toIndex = end;

            tasks.add(() -> {
                for (int i = fromIndex; i < toIndex; i++) {
                    Body body = bodies.get(i);
                    V2d totalForce = NBodySimulation.computeTotalGForceOnBody(body, bodies);
                    V2d acc = new V2d(totalForce).scalarMul(1.0 / body.getMass());
                    body.updateVelocity(acc, dt);
                }
                return null;
            });

            start = end;
        }

        return tasks;
    }

    private void cancelRemaining(List<Future<Void>> futures) {
        for (Future<Void> f : futures) {
            if (!f.isDone()) {
                f.cancel(true);
            }
        }
    }

    @Override
    public void runSteps(int steps) throws InterruptedException {
        for (int i = 0; i < steps; i++) {
            step();
        }
    }

    @Override
    public List<? extends BodyView> getBodies() {
        // Vista in sola lettura sui corpi reali; la copia per la GUI e' a carico del controller.
        return Collections.unmodifiableList(bodies);
    }

    @Override
    public double getVirtualTime() {
        return virtualTime;
    }

    @Override
    public void shutdown() {
        executor.shutdown();
    }
}