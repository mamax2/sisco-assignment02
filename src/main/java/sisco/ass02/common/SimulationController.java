package sisco.ass02.common;

/**
 * Comandi della GUI
 */
public interface SimulationController {
    void start();
    void pause();
    void stepOnce();
    void stop();
    SimulationState getState();
}