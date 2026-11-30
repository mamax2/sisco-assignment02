//fede
package sisco.ass02.gui;

import sisco.ass02.common.BodyView;

import javax.swing.JPanel;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Collections;
import java.util.List;

public class BodiesPanel extends JPanel {

    private List<? extends BodyView> bodies = Collections.emptyList();

    public BodiesPanel() {
        setBackground(Color.BLACK);
    }

    public void updateBodies(List<? extends BodyView> snapshot) {
        this.bodies = snapshot != null ? snapshot : Collections.emptyList();
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);

        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }

            // Centro del pannello e fattore di scala uniforme per mappare [-1.0, 1.0]
            // senza deformare le proporzioni se la finestra viene ridimensionata.
            double centerX = width / 2.0;
            double centerY = height / 2.0;
            double scale = Math.min(width, height) / 2.0 * 0.9; // 0.9 lascia un piccolo margine

            g2.setColor(Color.CYAN);

            for (BodyView body : bodies) {
                double screenX = centerX + body.getX() * scale;
                // In Swing l'asse Y cresce verso il basso, quindi invertiamo il segno di Y
                double screenY = centerY - body.getY() * scale;

                // Raggio visivo minimo leggibile, leggermente influenzato dalla massa
                int radius = Math.max(2, Math.min(8, (int) Math.round(2.0 + Math.sqrt(Math.max(0.0, body.getMass())))));
                int drawX = (int) Math.round(screenX - radius);
                int drawY = (int) Math.round(screenY - radius);

                g2.fillOval(drawX, drawY, radius * 2, radius * 2);
            }
        } finally {
            g2.dispose();
        }
    }
}