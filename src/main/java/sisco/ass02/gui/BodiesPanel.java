package sisco.ass02.gui;

import sisco.ass02.common.BodyView;

import javax.swing.JPanel;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.Collections;
import java.util.List;

/**
 * Pannello che disegna i corpi (lo spazio [-1, 1] x [-1, 1] scalato sulla finestra).
 */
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

            // stessa scala su x e y, così le proporzioni restano giuste ridimensionando
            double centerX = width / 2.0;
            double centerY = height / 2.0;
            double scale = Math.min(width, height) / 2.0 * 0.9; // 0.9 lascia un piccolo margine

            g2.setColor(Color.CYAN);

            for (BodyView body : bodies) {
                double screenX = centerX + body.getX() * scale;
                // fatto cosi perchè in swing l'asse y cresce verso il basso
                double screenY = centerY - body.getY() * scale;

                // raggio tra 2 e 8 pixel, cresce un po' con la massa
                int radius = Math.max(2, Math.min(8, (int) Math.round(2.0 + Math.sqrt(body.getMass()))));
                int drawX = (int) Math.round(screenX - radius);
                int drawY = (int) Math.round(screenY - radius);

                g2.fillOval(drawX, drawY, radius * 2, radius * 2);
            }
        } finally {
            g2.dispose();
        }
    }
}