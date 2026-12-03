package sisco.ass02.exec;

import sisco.ass02.common.BodyView;
import sisco.ass02.common.SimulationEngine;
import sisco.ass02.common.n_body_seq.Body;
import sisco.ass02.common.n_body_seq.NBodySimulation;
import sisco.ass02.common.n_body_seq.V2d;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Motore task-based: a ogni step la fase 1 (velocità) viene divisa in task
 * eseguiti da un pool fisso di thread; la fase 2 (posizioni) la fa il chiamante.
 */
public class ExecutorEngine implements SimulationEngine {

    private final List<Body> bodies;
    private final double dt;
    private final int numThreads;
    private final ExecutorService executor;
    private double virtualTime;

    public ExecutorEngine(List<Body> bodies, double dt, int numThreads) {
        this.bodies = bodies;
        this.dt = dt;
        this.numThreads = Math.max(1, numThreads);
        this.executor = Executors.newFixedThreadPool(this.numThreads);
    }

    @Override
    public void step() throws InterruptedException {
        if (!bodies.isEmpty()) {
            // fase 1: invokeAll ritorna quando tutti i task sono finiti (fa da barriera)
            List<Future<Void>> futures = executor.invokeAll(createVelocityTasks());
            checkErrors(futures);

            // fase 2: tutte le velocità sono aggiornate, posso spostare i corpi
            for (Body b : bodies) {
                b.updatePos(dt);
            }
        }
        virtualTime += dt;
    }

    // divido i corpi in blocchi, un task per blocco e non un task per corpo
    private List<Callable<Void>> createVelocityTasks() {
        int nBodies = bodies.size();
        int nTasks = Math.min(numThreads, nBodies);
        int chunk = nBodies / nTasks;
        int remainder = nBodies % nTasks;

        List<Callable<Void>> tasks = new ArrayList<>(nTasks);
        int from = 0;
        for (int t = 0; t < nTasks; t++) {
            int to = from + chunk + (t < remainder ? 1 : 0);
            tasks.add(velocityTask(from, to));
            from = to;
        }
        return tasks;
    }

    private Callable<Void> velocityTask(int from, int to) {
        return () -> {
            for (int i = from; i < to; i++) {
                Body b = bodies.get(i);
                V2d totalForce = NBodySimulation.computeTotalGForceOnBody(b, bodies);
                V2d acc = new V2d(totalForce).scalarMul(1.0 / b.getMass());
                b.updateVelocity(acc, dt);
            }
            return null;
        };
    }

    // se un task è fallito rilancio la sua eccezione nel thread chiamante
    private void checkErrors(List<Future<Void>> futures) throws InterruptedException {
        for (Future<Void> f : futures) {
            try {
                f.get();
            } catch (ExecutionException e) {
                throw new IllegalStateException("errore nel calcolo dello step", e.getCause());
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
