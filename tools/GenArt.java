import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class GenArt {

    static final int S = 2;          // scale factor (virtual 450 -> 900 px)
    static final int V = 450 * S;    // virtual size in px
    static final int C = V / 2;

    static void init() {
        System.setProperty("java.awt.headless", "true");
    }

    static Graphics2D g2d(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return g;
    }

    static BufferedImage rgba(int w, int h) {
        return new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
    }

    static void save(BufferedImage img, String path) throws Exception {
        File f = new File(path);
        f.getParentFile().mkdirs();
        ImageIO.write(img, "png", f);
        System.out.println("wrote " + path + " (" + img.getWidth() + "x" + img.getHeight() + ")");
    }

    static void drawDialBase(Graphics2D g) {
        // radial gradient background
        RadialGradientPaint bg = new RadialGradientPaint(
                new Point2D.Float(C, C - 80), 640f,
                new float[]{0f, 0.55f, 1f},
                new Color[]{new Color(0x1A212B), new Color(0x0E1218), new Color(0x07090C)});
        g.setPaint(bg);
        g.fillOval(-1, -1, V + 2, V + 2);

        // no bezel: the calendar band IS the outer edge
        // band track: center r=424 (RingRenderer BAND_RADIUS must match = 212/450)
        g.setColor(new Color(0x151A21));
        g.setStroke(new BasicStroke(44f));
        g.drawOval(C - 424, C - 424, 848, 848);

        // ticks (flush with the band's inner edge)
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6.0 - 90.0);
            boolean hour = i % 5 == 0;
            double r1 = hour ? 443 : 444;
            double r2 = hour ? 390 : 428;
            g.setColor(hour ? new Color(0xE8EAED) : new Color(0x5A616B));
            g.setStroke(new BasicStroke(hour ? 8f : 5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
            g.drawLine(
                    (int) Math.round(C + r1 * Math.cos(a)), (int) Math.round(C + r1 * Math.sin(a)),
                    (int) Math.round(C + r2 * Math.cos(a)), (int) Math.round(C + r2 * Math.sin(a)));
        }

        // center hub: hollow ring the hands sit on (their rounded bases end inside the hole)
        g.setColor(new Color(0xF2F4F8));
        g.setStroke(new BasicStroke(10f));
        g.drawOval(C - 19, C - 19, 38, 38);

        // numbers (maximum useful area)
        g.setColor(new Color(0xE8EAED));
        g.setFont(new Font("Baskerville", Font.PLAIN, 88));
        FontMetrics fm = g.getFontMetrics();
        for (int h = 1; h <= 12; h++) {
            double a = Math.toRadians(h * 30.0 - 90.0);
            double r = 322;
            double x = C + r * Math.cos(a);
            double y = C + r * Math.sin(a);
            String s = String.valueOf(h);
            int w = fm.stringWidth(s);
            g.drawString(s, (float) (x - w / 2.0), (float) (y + (fm.getAscent() - fm.getDescent()) / 2.0));
        }
    }

    static BufferedImage dial() {
        BufferedImage img = rgba(V, V);
        Graphics2D g = g2d(img);
        drawDialBase(g);
        g.dispose();
        return img;
    }

    // "Stick" hand: flat-based bar starting at the edge of the hub ring
    // (distance rbase from the pivot), constant width, taper only at the very
    // tip, long slot cutout running from the bar's base almost to the tip.
    static Path2D breguet(int cx, int py, int rbase, int tipY, int taperEndY,
                          int halfW, int holeHalfW, int slotTopY) {
        int baseY = py - rbase;
        Path2D p = new Path2D.Double();
        p.setWindingRule(Path2D.WIND_EVEN_ODD);
        p.moveTo(cx - halfW, baseY);
        p.lineTo(cx - halfW, taperEndY);
        p.lineTo(cx, tipY);
        p.lineTo(cx + halfW, taperEndY);
        p.lineTo(cx + halfW, baseY);
        p.closePath();
        p.moveTo(cx - holeHalfW, baseY);
        p.lineTo(cx + holeHalfW, baseY);
        p.lineTo(cx + holeHalfW, slotTopY);
        p.lineTo(cx - holeHalfW, slotTopY);
        p.closePath();
        return p;
    }

    // hand box: 28 x 236, pivot (14, 194)  [design 14 x 118, x=218 y=128 w=14]
    static BufferedImage hourHand() {
        BufferedImage img = rgba(28, 236);
        Graphics2D g = g2d(img);
        g.setColor(new Color(0xF2F4F8));
        g.fill(breguet(14, 194, 24, 8, 34, 12, 7, 48));
        g.dispose();
        return img;
    }

    // hand box: 24 x 444, pivot (12, 396)  [design 12 x 222, x=219 y=27 w=12]
    static BufferedImage minuteHand() {
        BufferedImage img = rgba(24, 444);
        Graphics2D g = g2d(img);
        g.setColor(new Color(0xF2F4F8));
        g.fill(breguet(12, 396, 24, 8, 40, 9, 5, 50));
        g.dispose();
        return img;
    }

    // hand box: 24 x 484, pivot (12, 416)  [design 12 x 242, x=219 y=17 w=12]
    static BufferedImage secondHand() {
        BufferedImage img = rgba(24, 484);
        Graphics2D g = g2d(img);
        g.setColor(new Color(0xFF6D5A));
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(12, 454, 12, 12);
        g.fillOval(12 - 7, 454 - 7, 14, 14);   // counterweight (clears the hub ring)
        g.fillOval(12 - 6, 12 - 6, 12, 12);    // tip marker (now pointer on the band)
        g.dispose();
        return img;
    }

    // angleDeg: clock-face angle, clockwise from 12 o'clock
    static void drawRotated(Graphics2D g, BufferedImage hand, int handW, int handH, int pivotY, double angleDeg) {
        g.translate(C, C);
        g.rotate(Math.toRadians(angleDeg));
        g.drawImage(hand, handW / -2, -pivotY, handW, handH, null);
        g.rotate(Math.toRadians(-angleDeg));
        g.translate(-C, -C);
    }

    // base glass colors (ARGB), same as RingRenderer
    static final int GLOW_COLOR = 0x2E6FD1FF;
    static final int BODY_INNER = 0x4DA8E4FF;
    static final int BODY_MID = 0xA66FC3FF;
    static final int BODY_OUTER = 0xCC3F9FD8;
    static final int EDGE_COLOR = 0x99CDEBFF;
    static final float NORMAL_ALPHA = 0.55f;

    static int scaled(int color, float factor) {
        int a = (int) ((color >>> 24) * factor);
        if (a < 0) a = 0;
        if (a > 255) a = 255;
        return (color & 0x00FFFFFF) | (a << 24);
    }

    // 12-hour dial mapping (same as RingRenderer): 00:00/12:00 at the top,
    // clockwise; hours given in 24h are reduced mod 12. AWT angles are
    // counter-clockwise positive, so canvas CW angles are negated.
    // "Liquid Glass" look: wide soft glow + translucent body with a radial
    // gradient (light inner rim -> deep outer rim) + bright thin edge.
    // Overlaps are denser (full alpha), plain events more transparent.
    static void drawArc(Graphics2D g, double startH, double endH, boolean overlapped) {
        double a0 = (startH % 12.0) / 12.0 * 360.0 - 90.0;
        double a1 = (endH % 12.0) / 12.0 * 360.0 - 90.0;
        double sweep = a1 - a0;
        while (sweep < 2.0) sweep += 360.0;
        float alpha = overlapped ? 1f : NORMAL_ALPHA;

        double r = 424, sw = 17;

        // 1) soft glow
        g.setColor(new Color(scaled(GLOW_COLOR, alpha), true));
        g.setStroke(new BasicStroke((float) (sw * 1.7), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(C - r, C - r, 2 * r, 2 * r, -a0, -sweep, Arc2D.OPEN));

        // 2) translucent glass body: transparent light inner rim -> deep outer rim
        float rInF = (float) ((r - sw / 2) / (r + sw * 0.8));
        float rMidF = (float) (r / (r + sw * 0.8));
        float rOutF = (float) ((r + sw / 2) / (r + sw * 0.8));
        RadialGradientPaint body = new RadialGradientPaint(
                new Point2D.Float(C, C), (float) (r + sw * 0.8),
                new float[]{0f, rInF, rMidF, rOutF, 1f},
                new Color[]{
                        new Color(0x00000000, true),
                        new Color(scaled(BODY_INNER, alpha), true),
                        new Color(scaled(BODY_MID, alpha), true),
                        new Color(scaled(BODY_OUTER, alpha), true),
                        new Color(0x00000000, true),
                },
                RadialGradientPaint.CycleMethod.NO_CYCLE);
        g.setPaint(body);
        g.setStroke(new BasicStroke((float) sw, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(C - r, C - r, 2 * r, 2 * r, -a0, -sweep, Arc2D.OPEN));

        // 3) bright edge highlight on the outer rim
        double rh = r + sw * 0.30;
        g.setColor(new Color(scaled(EDGE_COLOR, alpha), true));
        g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Arc2D.Double(C - rh, C - rh, 2 * rh, 2 * rh, -a0, -sweep, Arc2D.OPEN));
    }

    static BufferedImage preview() throws Exception {
        BufferedImage img = dial();
        Graphics2D g = g2d(img);

        drawArc(g, 9.0, 10.5, false);
        drawArc(g, 11.5, 12.5, false);
        drawArc(g, 15.0, 17.0, false);
        drawArc(g, 15.5, 16.5, true);
        drawArc(g, 19.0, 19.75, false);

        BufferedImage hh = hourHand();
        BufferedImage mh = minuteHand();
        BufferedImage sh = secondHand();
        // 10:08:32
        drawRotated(g, hh, hh.getWidth(), hh.getHeight(), 194, (10 + 8.0 / 60.0) / 12.0 * 360.0);
        drawRotated(g, mh, mh.getWidth(), mh.getHeight(), 396, (8 + 32.0 / 60.0) / 60.0 * 360.0);
        drawRotated(g, sh, sh.getWidth(), sh.getHeight(), 416, 32.0 / 60.0 * 360.0);

        // center dot (matches watchface.xml 6x6 dot at 2x; hollow ring hub lives on dial)
        g.setColor(new Color(0xFF6D5A));
        g.fillOval(C - 6, C - 6, 12, 12);
        g.dispose();
        return img;
    }

    public static void main(String[] args) throws Exception {
        init();
        String out = args[0];
        save(dial(), out + "/dial.png");
        save(hourHand(), out + "/hour_hand.png");
        save(minuteHand(), out + "/minute_hand.png");
        save(secondHand(), out + "/second_hand.png");
        save(preview(), out + "/preview.png");
    }
}
