import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Line2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/** Draws the app's icon for all systems: java tools/Icon.java */
public class Icon {
    public static void main(String[] args) throws IOException {
        Path folder = Path.of("packaging");
        for (int size : new int[] {32, 128, 256}) {
            Files.write(
                    Path.of("src/main/resources/de/schliweb/notepadfx/ui/icon-" + size + ".png"),
                    png(size));
        }
        Files.write(folder.resolve("icon.png"), png(512));
        Files.write(folder.resolve("icon.ico"), ico(16, 24, 32, 48, 64, 256));
        Files.write(folder.resolve("icon.icns"), icns());
    }

    private static byte[] png(int size) throws IOException {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 100.0, size / 100.0);
        g.setColor(new Color(0x1565C0));
        g.fill(new RoundRectangle2D.Double(10, 10, 80, 80, 36, 36));
        // Lines of a text, one of them marked, with the caret behind it.
        g.setStroke(new BasicStroke(6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Color.WHITE);
        g.draw(new Line2D.Double(28, 31, 68, 31));
        g.draw(new Line2D.Double(28, 69, 60, 69));
        g.setColor(new Color(0xFFCB2E));
        g.draw(new Line2D.Double(28, 50, 52, 50));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(64, 42, 64, 58));
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static byte[] ico(int... sizes) throws IOException {
        ByteArrayOutputStream images = new ByteArrayOutputStream();
        ByteBuffer index =
                ByteBuffer.allocate(6 + 16 * sizes.length).order(ByteOrder.LITTLE_ENDIAN);
        index.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        for (int size : sizes) {
            byte[] png = png(size);
            index.put((byte) size).put((byte) size).putShort((short) 0); // 256 is written as 0
            index.putShort((short) 1).putShort((short) 32);
            index.putInt(png.length).putInt(index.capacity() + images.size());
            images.writeBytes(png);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(index.array());
        images.writeTo(out);
        return out.toByteArray();
    }

    private static byte[] icns() throws IOException {
        Map<String, Integer> kinds = new LinkedHashMap<>();
        kinds.put("icp4", 16);
        kinds.put("ic11", 32);
        kinds.put("icp5", 32);
        kinds.put("ic12", 64);
        kinds.put("ic07", 128);
        kinds.put("ic13", 256);
        kinds.put("ic08", 256);
        kinds.put("ic14", 512);
        kinds.put("ic09", 512);
        kinds.put("ic10", 1024);
        ByteArrayOutputStream images = new ByteArrayOutputStream();
        for (Map.Entry<String, Integer> kind : kinds.entrySet()) {
            images.writeBytes(block(kind.getKey(), png(kind.getValue())));
        }
        return block("icns", images.toByteArray());
    }

    private static byte[] block(String name, byte[] content) {
        return ByteBuffer.allocate(8 + content.length)
                .put(name.getBytes(StandardCharsets.US_ASCII))
                .putInt(8 + content.length)
                .put(content)
                .array();
    }
}
