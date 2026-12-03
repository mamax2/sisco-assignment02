package sisco.ass02.common;

import java.util.List;

/**
 * Motore di simulazione(interfaccia comune alla versione multithread e a quella con Executor)
 */
public interface SimulationEngine {

    /** Esegue un singolo step */
    void step() throws InterruptedException;

    /** Esegue M step consecutivi (senza GUI) */
    void runSteps(int steps) throws InterruptedException;

    /**
     * Vista in sola lettura sui corpi veri.
     * Va letta tra uno step e l'altro; per la GUI serve una copia.
     */
    List<? extends BodyView> getBodies();

    /** Tempo virtuale corrente */
    double getVirtualTime();

    /**
     * Libera le risorse, va chiamato dallo stesso thread che chiama step(), quando non c'è uno step in corso.
     *  Dopo shutdown() non si può più chiamare step().
     */
    void shutdown();
}
