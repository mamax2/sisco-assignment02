package sisco.ass02.gui;

import sisco.ass02.common.BodyView;
import sisco.ass02.common.SimulationController;
import sisco.ass02.common.SimulationListener;
import sisco.ass02.common.SimulationState;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.List;

/**
 * Finestra della simulazione 
 */
public class SimulationFrame extends JFrame implements SimulationListener {

    private final BodiesPanel bodiesPanel = new BodiesPanel();
    private final JLabel statusLabel = new JLabel();

    private final JButton startBtn = new JButton("Start");
    private final JButton pauseBtn = new JButton("Pause");
    private final JButton stepBtn = new JButton("Step");
    private final JButton stopBtn = new JButton("Stop");

    private SimulationController controller;
    private long lastStepNumber;
    private double lastVirtualTime;

    public SimulationFrame() {
        super("N-Body Simulation");
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setLayout(new BorderLayout());

        JPanel controls = new JPanel();
        controls.add(startBtn);
        controls.add(pauseBtn);
        controls.add(stepBtn);
        controls.add(stopBtn);

        add(statusLabel, BorderLayout.NORTH);
        add(bodiesPanel, BorderLayout.CENTER);
        add(controls, BorderLayout.SOUTH);

        setSize(800, 600);
        setLocationRelativeTo(null);

        startBtn.addActionListener(e -> onCommand(() -> controller.start()));
        pauseBtn.addActionListener(e -> onCommand(() -> controller.pause()));
        stepBtn.addActionListener(e -> onCommand(() -> controller.stepOnce()));
        stopBtn.addActionListener(e -> onCommand(() -> controller.stop()));
        refreshControls(SimulationState.IDLE);

        // chiudendo la finestra fermo la simulazione
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                onCommand(() -> controller.stop());
                dispose();
            }
        });
    }

    public void setController(SimulationController controller) {
        this.controller = controller;
        refreshControls(controller.getState());
    }

    private void onCommand(Runnable command) {
        if (controller != null) {
            command.run();
            refreshControls(controller.getState());
        }
    }

    // abilito solo i pulsanti che hanno senso nello stato corrente
    private void refreshControls(SimulationState state) {
        startBtn.setEnabled(state == SimulationState.IDLE || state == SimulationState.PAUSED);
        pauseBtn.setEnabled(state == SimulationState.RUNNING);
        stepBtn.setEnabled(state == SimulationState.IDLE || state == SimulationState.PAUSED);
        stopBtn.setEnabled(state != SimulationState.STOPPED);

        statusLabel.setText(String.format("Stato: %s | Step: %d | vt: %.3f",
                state, lastStepNumber, lastVirtualTime));
    }

    @Override
    public void onStepCompleted(List<? extends BodyView> bodies, double virtualTime, long stepNumber) {
        // chiamato dal thread della simulazione: invokeAndWait + paintImmediately fanno
        // aspettare che lo step sia disegnato prima del successivo, così si vede ogni step
        try {
            SwingUtilities.invokeAndWait(() -> {
                lastStepNumber = stepNumber;
                lastVirtualTime = virtualTime;
                bodiesPanel.updateBodies(bodies);
                bodiesPanel.paintImmediately(0, 0, bodiesPanel.getWidth(), bodiesPanel.getHeight());
                refreshControls(controller.getState());
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("errore durante il disegno dello step", e.getCause());
        }
    }
}
