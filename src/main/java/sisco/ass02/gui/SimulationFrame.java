//fede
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
import java.util.List;
import java.util.Objects;

public class SimulationFrame extends JFrame implements SimulationListener {

    private final BodiesPanel bodiesPanel = new BodiesPanel();
    private final JLabel statusLabel = new JLabel("Stato: IDLE | Step: 0 | vt: 0.00");

    private final JButton startBtn = new JButton("Start");
    private final JButton pauseBtn = new JButton("Pause");
    private final JButton resumeBtn = new JButton("Resume");
    private final JButton stepBtn = new JButton("Step");
    private final JButton stopBtn = new JButton("Stop");

    private SimulationController controller;
    private long lastStepNumber = 0;
    private double lastVirtualTime = 0.0;

    public SimulationFrame() {
        super("N-Body Simulation");
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        setLayout(new BorderLayout());

        JPanel controls = new JPanel();
        controls.add(startBtn);
        controls.add(pauseBtn);
        controls.add(resumeBtn);
        controls.add(stepBtn);
        controls.add(stopBtn);

        add(statusLabel, BorderLayout.NORTH);
        add(bodiesPanel, BorderLayout.CENTER);
        add(controls, BorderLayout.SOUTH);

        setSize(800, 600);
        setLocationRelativeTo(null);

        bindActions();
        refreshControlsState(SimulationState.IDLE);

        // Quando l'utente chiude la finestra, fermiamo ordinatamente il controller
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (controller != null) {
                    controller.stop();
                }
                dispose();
            }
        });
    }

    /**
     * Collega il controller alla finestra dopo la creazione (o prima di mostrare la GUI).
     */
    public void setController(SimulationController controller) {
        this.controller = Objects.requireNonNull(controller);
        refreshControlsState(controller.getState());
    }

    private void bindActions() {
        startBtn.addActionListener(e -> {
            if (controller == null) return;
            controller.start();
            refreshControlsState(controller.getState());
        });

        pauseBtn.addActionListener(e -> {
            if (controller == null) return;
            controller.pause();
            refreshControlsState(controller.getState());
        });

        resumeBtn.addActionListener(e -> {
            if (controller == null) return;
            controller.resume();
            refreshControlsState(controller.getState());
        });

        stepBtn.addActionListener(e -> {
            if (controller == null) return;
            controller.stepOnce();
            refreshControlsState(controller.getState());
        });

        stopBtn.addActionListener(e -> {
            if (controller == null) return;
            controller.stop();
            refreshControlsState(controller.getState());
        });
    }

    /**
     * Aggiorna abilitazione pulsanti e testo di stato sullo stato corrente della simulazione.
     */
    private void refreshControlsState(SimulationState state) {
        boolean isIdle = state == SimulationState.IDLE;
        boolean isRunning = state == SimulationState.RUNNING;
        boolean isPaused = state == SimulationState.PAUSED;
        boolean isStopped = state == SimulationState.STOPPED;

        startBtn.setEnabled(isIdle && !isStopped);
        pauseBtn.setEnabled(isRunning);
        resumeBtn.setEnabled(isPaused);
        stepBtn.setEnabled(isIdle || isPaused);
        stopBtn.setEnabled(!isStopped);

        statusLabel.setText(String.format(
                "Stato: %s | Step: %d | vt: %.3f",
                state, lastStepNumber, lastVirtualTime
        ));
    }

    @Override
    public void onStepCompleted(List<? extends BodyView> bodies, double virtualTime, long stepNumber) {
        // Eseguito sul thread di simulazione: portiamo l'aggiornamento grafico sull'EDT.
        SwingUtilities.invokeLater(() -> {
            this.lastStepNumber = stepNumber;
            this.lastVirtualTime = virtualTime;
            bodiesPanel.updateBodies(bodies);

            SimulationState currentState = (controller != null)
                    ? controller.getState()
                    : SimulationState.RUNNING;
            refreshControlsState(currentState);
        });
    }
}