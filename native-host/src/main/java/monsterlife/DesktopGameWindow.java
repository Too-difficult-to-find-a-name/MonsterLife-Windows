package monsterlife;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;

/** Resizable Swing presentation surface for the real ANGLE framebuffer. */
public final class DesktopGameWindow implements AutoCloseable {
    private final GraphicsHost graphics;
    private final JFrame frame;
    private final GamePanel game;
    private final JLabel status=new JLabel("Starting original game…");
    private final AtomicReference<GameInput> input=new AtomicReference<>();
    private volatile boolean open=true;
    private boolean pointerDown;
    private int lastX,lastY,lastWidth,lastHeight;

    public DesktopGameWindow(GraphicsHost graphics){
        if(GraphicsEnvironment.isHeadless())throw new IllegalStateException("Interactive test requires a Windows desktop session");
        this.graphics=graphics;
        this.game=new GamePanel(graphics.width,graphics.height);
        frame=new JFrame("Monster Life — Windows Native Test");
        onEdtAndWait(()->{
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            frame.setLayout(new BorderLayout());
            frame.add(game,BorderLayout.CENTER);status.setBorder(BorderFactory.createEmptyBorder(4,8,4,8));frame.add(status,BorderLayout.SOUTH);
            frame.setMinimumSize(new Dimension(480,300));frame.setSize(1000,600);frame.setLocationByPlatform(true);
            frame.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("released SPACE"),"shake");
            frame.getRootPane().getActionMap().put("shake",new AbstractAction(){
                @Override public void actionPerformed(ActionEvent event){
                    GameInput target=input.get();
                    if(target!=null)target.requestShake();
                }
            });
            for(boolean down:new boolean[]{true,false}){
                String action=down?"backDown":"backUp";
                frame.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
                    .put(KeyStroke.getKeyStroke(down?"pressed ESCAPE":"released ESCAPE"),action);
                frame.getRootPane().getActionMap().put(action,new AbstractAction(){
                    @Override public void actionPerformed(ActionEvent event){
                        GameInput target=input.get();
                        if(target!=null)target.postBack(down);
                    }
                });
            }
            game.setFocusable(true);game.addMouseListener(mouseListener());game.addMouseMotionListener(mouseMotionListener());
            frame.addWindowListener(new WindowAdapter(){
                @Override public void windowClosing(WindowEvent event){closeRequested();}
                @Override public void windowClosed(WindowEvent event){open=false;}
            });
            frame.addWindowFocusListener(new WindowAdapter(){
                @Override public void windowLostFocus(WindowEvent event){if(pointerDown)releaseAt(lastX,lastY,lastWidth,lastHeight);}
            });
            frame.setVisible(true);game.requestFocusInWindow();
        });
        StartupTrace.record("desktop_window_opened","surface_width",graphics.width,"surface_height",graphics.height,
            "input","mouse-down/move/up","resize","aspect-preserving-letterbox");
    }
    private static void onEdtAndWait(Runnable action){
        if(SwingUtilities.isEventDispatchThread()){action.run();return;}
        try{SwingUtilities.invokeAndWait(action);}catch(Exception failure){throw new IllegalStateException("Cannot create desktop game window",failure);}
    }
    public boolean isOpen(){return open;}
    public void attachInput(GameInput value){input.set(value);}
    public void presentFrame(){
        if(!open)return;
        BufferedImage image=graphics.readbackImage();
        SwingUtilities.invokeLater(()->{if(open){game.setFrame(image);game.repaint();}});
    }
    public void showNotice(String message) {
        SwingUtilities.invokeLater(() -> {
            if (open) {
                game.showNotice(message);
            }
        });
    }
    public void updateStatus(String text) {
        SwingUtilities.invokeLater(() -> {
            if (open) {
                status.setText(text + "   |   Space: Shake   |   Esc: Back");
            }
        });
    }
    private MouseAdapter mouseListener(){return new MouseAdapter(){
        @Override public void mousePressed(MouseEvent event){
            if(!SwingUtilities.isLeftMouseButton(event))return;
            GameInput target=input.get();if(target==null)return;
            try{
                target.postDown(event.getX(),event.getY(),game.getWidth(),game.getHeight());
                pointerDown=true;remember(event);
            }catch(IllegalArgumentException outside){StartupTrace.record("desktop_input_rejected","kind","down","reason",outside.getMessage());}
        }
        @Override public void mouseReleased(MouseEvent event){if(SwingUtilities.isLeftMouseButton(event))releaseAt(event.getX(),event.getY(),game.getWidth(),game.getHeight());}
    };}
    private MouseAdapter mouseMotionListener(){return new MouseAdapter(){
        @Override public void mouseDragged(MouseEvent event){
            if(!pointerDown)return;GameInput target=input.get();if(target==null)return;
            try{target.postMove(event.getX(),event.getY(),game.getWidth(),game.getHeight());remember(event);}
            catch(IllegalArgumentException outside){StartupTrace.record("desktop_input_rejected","kind","move","reason",outside.getMessage());}
        }
    };}
    private void releaseAt(int x,int y,int width,int height){
        if(!pointerDown)return;pointerDown=false;GameInput target=input.get();if(target==null)return;
        try{target.postUp(x,y,width,height);remember(x,y,width,height);}
        catch(IllegalArgumentException outside){
            if(lastWidth>0&&lastHeight>0)target.postUp(lastX,lastY,lastWidth,lastHeight);
            StartupTrace.record("desktop_input_release_clamped","reason",outside.getMessage());
        }
    }
    private void remember(MouseEvent event){remember(event.getX(),event.getY(),game.getWidth(),game.getHeight());}
    private void remember(int x,int y,int width,int height){lastX=x;lastY=y;lastWidth=width;lastHeight=height;}
    private void closeRequested(){
        if(!open)return;
        if(pointerDown)releaseAt(lastX,lastY,lastWidth,lastHeight);
        open=false;StartupTrace.record("desktop_window_closed","reason","user");frame.dispose();
    }
    @Override public void close(){
        if(!open)return;open=false;
        onEdtAndWait(()->frame.dispose());
    }

    static final class GamePanel extends JPanel {
        private volatile BufferedImage image;
        private String[] noticeLines = {};
        private final Timer dismissNotice = new Timer(8000, e -> {
            noticeLines = new String[0];
            repaint();
        });
        GamePanel(int width, int height) {
            setBackground(Color.BLACK);
            setPreferredSize(new Dimension(width, height));
            dismissNotice.setRepeats(false);
        }
        void showNotice(String message) {
            noticeLines = message.split("\\R");
            getAccessibleContext().setAccessibleDescription(message);
            dismissNotice.restart();
            repaint();
        }
        void setFrame(BufferedImage value){image=value;}
        @Override protected void paintComponent(Graphics graphics2){
            super.paintComponent(graphics2);BufferedImage current=image;if(current==null)return;
            Graphics2D g=(Graphics2D)graphics2.create();
            try{
                double scale=Math.min((double)getWidth()/current.getWidth(),(double)getHeight()/current.getHeight());
                int width=Math.max(1,(int)Math.floor(current.getWidth()*scale));
                int height=Math.max(1,(int)Math.floor(current.getHeight()*scale));
                int x=(getWidth()-width)/2,y=(getHeight()-height)/2;
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(current,x,y,width,height,null);
                if (noticeLines.length > 0) paintNotice(g, x, y, width, height);
            }finally{g.dispose();}
        }
        private void paintNotice(Graphics2D g, int x, int y, int width, int height) {
            int size = Math.max(13, Math.min(23, width / 45));
            g.setFont(getFont().deriveFont(Font.BOLD, (float) size));
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            FontMetrics metrics = g.getFontMetrics();
            int textWidth = 0;
            for (String line : noticeLines) textWidth = Math.max(textWidth, metrics.stringWidth(line));
            if (textWidth > width - 32 && textWidth > 0) {
                g.setFont(g.getFont().deriveFont(Math.max(1f, size * (width - 32f) / textWidth)));
                metrics = g.getFontMetrics();
                textWidth = 0;
                for (String line : noticeLines) textWidth = Math.max(textWidth, metrics.stringWidth(line));
            }
            int boxWidth = textWidth + 24;
            int left = x + (width - boxWidth) / 2;
            int top = y + height / 8;
            g.setColor(new Color(20, 34, 47, 245));
            g.fillRoundRect(left, top, boxWidth, metrics.getHeight() * noticeLines.length + 16, 16, 16);
            g.setColor(Color.WHITE);
            int baseline = top + 8 + metrics.getAscent();
            for (String line : noticeLines) {
                g.drawString(line, x + (width - metrics.stringWidth(line)) / 2, baseline);
                baseline += metrics.getHeight();
            }
        }
    }
}
