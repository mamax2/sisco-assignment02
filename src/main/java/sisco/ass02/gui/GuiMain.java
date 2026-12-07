package sisco.ass02.gui;

import sisco.ass02.common.SimulationConfig;
import sisco.ass02.common.n_body_seq.NBodySimulation;
import sisco.ass02.exec.ExecutorEngine;

import javax.swing.SwingUtilities;

/**
 * Versione con GUI usa il motore con Executor.
 */
public class GuiMain {

    public static void main(String[] args) {
        NBodySimulation initSim = new NBodySimulation();
        initSim.initRandom(SimulationConfig.DEFAULT_BODIES, SimulationConfig.DEFAULT_SEED);

        ExecutorEngine engine = new ExecutorEngine(
                initSim.getBodies(),
                SimulationConfig.DEFAULT_DT,
                SimulationConfig.DEFAULT_THREADS
        );

        System.out.println("[main] simulazione con GUI: " + SimulationConfig.DEFAULT_BODIES + " corpi, "
                + SimulationConfig.DEFAULT_THREADS + " thread, dt = " + SimulationConfig.DEFAULT_DT);

        SwingUtilities.invokeLater(() -> {
            SimulationFrame frame = new SimulationFrame();
            DefaultSimulationController controller = new DefaultSimulationController(engine, frame);
            frame.setController(controller);
            frame.setVisible(true);
        });
    }
}