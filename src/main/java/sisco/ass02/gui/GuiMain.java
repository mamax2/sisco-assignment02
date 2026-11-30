//fede
package sisco.ass02.gui;

import sisco.ass02.common.SimulationConfig;
import sisco.ass02.exec.ExecutorEngine;
import sisco.ass02.n_body_seq.NBodySimulation;

import javax.swing.SwingUtilities;

public class GuiMain {

    public static void main(String[] args) {
        // 1. Inizializza i corpi con lo stesso seed del progetto per avere dati riproducibili
        NBodySimulation initSim = new NBodySimulation();
        initSim.initRandom(SimulationConfig.DEFAULT_BODIES, SimulationConfig.DEFAULT_SEED);

        // 2. Crea il motore basato su ExecutorService
        ExecutorEngine engine = new ExecutorEngine(
                initSim.getBodies(),
                SimulationConfig.DEFAULT_DT,
                SimulationConfig.DEFAULT_THREADS
        );

        // 3. Crea finestra e controller sull'Event Dispatch Thread e collegali
        SwingUtilities.invokeLater(() -> {
            SimulationFrame frame = new SimulationFrame();
            DefaultSimulationController controller = new DefaultSimulationController(engine, frame);
            frame.setController(controller);
            frame.setVisible(true);
        });
    }
}