package monsterlife;

import java.awt.Color;
import java.awt.image.BufferedImage;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShareNoticeTest {
    @Test void feedbackIsPaintedOverTheGameAtBothWindowSizes() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var guestFrame = new BufferedImage(960, 540, BufferedImage.TYPE_INT_RGB);
            for (int width : new int[]{480, 1440}) {
                var panel = new DesktopGameWindow.GamePanel(960, 540);
                panel.setSize(width, width * 9 / 16);
                panel.setFrame(guestFrame);
                var output = new BufferedImage(width, panel.getHeight(), BufferedImage.TYPE_INT_RGB);
                var brush = output.createGraphics();
                try {
                    String message = "Share saved locally\nShare task 1/3";
                    panel.showNotice(message);
                    panel.paint(brush);
                    assertEquals(message, panel.getAccessibleContext().getAccessibleDescription());
                    int brightRows = 0;
                    boolean previousBright = false;
                    for (int y = 0; y < panel.getHeight(); y++) {
                        boolean bright = false;
                        for (int x = 0; x < width && !bright; x++) {
                            bright = (output.getRGB(x, y) & 255) > 200;
                        }
                        if (bright && !previousBright) brightRows++;
                        previousBright = bright;
                    }
                    assertTrue(brightRows >= 2, "Expected two visible lines in the game viewport");
                    assertEquals(Color.BLACK.getRGB(), guestFrame.getRGB(480, 80));
                } finally {
                    brush.dispose();
                }
            }
        });
    }
}
