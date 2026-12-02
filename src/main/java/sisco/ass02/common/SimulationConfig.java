//fede
package sisco.ass02.common;

/**
 * Parametri comuni a tutti i motori, così si confrontano sugli stessi dati.
 */
public final class SimulationConfig {
    public static final int DEFAULT_BODIES = 500;
    public static final int DEFAULT_STEPS = 100;
    public static final double DEFAULT_DT = 0.01;   
    public static final long DEFAULT_SEED = 42L;
    public static final int DEFAULT_THREADS = Runtime.getRuntime().availableProcessors();

    private SimulationConfig() {
    }
}
