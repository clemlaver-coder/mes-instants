import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;

public class IconGen {
    public static void main(String[] args) throws Exception {
        int[] sizes = {48, 72, 96, 144, 192};
        String[] dirs = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
        File res = new File(args[0]);
        int S = 1024;
        BufferedImage master = new BufferedImage(S, S, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = master.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);

        // Background
        g.setColor(new Color(0x0B0E14));
        g.fill(new RoundRectangle2D.Float(0, 0, S, S, 220, 220));

        // Soft glow
        RadialGradientPaint glow = new RadialGradientPaint(
                new Point2D.Float(S / 2f, S / 2f), S * 0.55f,
                new float[]{0f, 1f},
                new Color[]{new Color(124, 92, 255, 90), new Color(124, 92, 255, 0)});
        g.setPaint(glow);
        g.fill(new Ellipse2D.Float(S * 0.05f, S * 0.05f, S * 0.9f, S * 0.9f));

        // Sound button pill
        float bx = S * 0.14f, by = S * 0.27f, bw = S * 0.54f, bh = S * 0.46f;
        RoundRectangle2D pill = new RoundRectangle2D.Float(bx, by, bw, bh, bh, bh);
        g.setPaint(new LinearGradientPaint(new Point2D.Float(bx, by), new Point2D.Float(bx + bw, by + bh),
                new float[]{0f, 1f}, new Color[]{new Color(0xFF2D75), new Color(0x7C5CFF)}));
        g.fill(pill);
        // Pill highlight
        g.setPaint(new LinearGradientPaint(new Point2D.Float(0, by), new Point2D.Float(0, by + bh * 0.5f),
                new float[]{0f, 1f}, new Color[]{new Color(255, 255, 255, 70), new Color(255, 255, 255, 0)}));
        g.fill(pill);

        // Play triangle
        g.setColor(Color.WHITE);
        Path2D tri = new Path2D.Float();
        float cx = bx + bw * 0.40f, cy = by + bh / 2f, r = bh * 0.24f;
        tri.moveTo(cx - r * 0.72f, cy - r);
        tri.lineTo(cx - r * 0.72f, cy + r);
        tri.lineTo(cx + r * 1.05f, cy);
        tri.closePath();
        g.fill(tri);

        // Sound waves
        g.setStroke(new BasicStroke(S * 0.035f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Color.WHITE);
        float wx = S * 0.76f, wy = S * 0.5f;
        for (int i = 0; i < 2; i++) {
            float rw = S * (0.085f + i * 0.075f);
            Arc2D arc = new Arc2D.Float(wx - rw, wy - rw, rw * 2, rw * 2, -45, 90, Arc2D.OPEN);
            g.draw(arc);
        }

        g.dispose();

        for (int i = 0; i < sizes.length; i++) {
            File dir = new File(res, "mipmap-" + dirs[i]);
            dir.mkdirs();
            BufferedImage out = new BufferedImage(sizes[i], sizes[i], BufferedImage.TYPE_INT_ARGB);
            Graphics2D og = out.createGraphics();
            og.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            og.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            og.drawImage(master, 0, 0, sizes[i], sizes[i], null);
            og.dispose();
            ImageIO.write(out, "png", new File(dir, "ic_launcher.png"));
        }
        System.out.println("Icons written to " + res);
    }
}
