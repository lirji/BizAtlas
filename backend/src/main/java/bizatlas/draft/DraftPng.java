package bizatlas.draft;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** 两版编辑端共用原图大小、像素边界和元数据剥离规则。 */
public final class DraftPng {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_EDGE = 4096;

    private DraftPng() {}

    /** 解析尺寸后再解码，重编码只保留像素及显示所需信息。 */
    public static byte[] normalize(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new Invalid(Reason.SIZE);
        var reader = ImageIO.getImageReadersByFormatName("PNG").next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes));
             var output = new ByteArrayOutputStream()) {
            reader.setInput(input, true, true);
            if (reader.getWidth(0) > MAX_EDGE || reader.getHeight(0) > MAX_EDGE) throw new Invalid(Reason.EDGE);
            ImageIO.write(reader.read(0), "PNG", output);
            if (output.size() > MAX_BYTES) throw new Invalid(Reason.PROCESSED_SIZE);
            return output.toByteArray();
        } catch (IOException invalid) {
            throw new Invalid(Reason.DECODE, invalid);
        } finally {
            reader.dispose();
        }
    }

    public enum Reason { SIZE, EDGE, PROCESSED_SIZE, DECODE }

    /** HTTP 适配层按各版本现行契约映射原因。 */
    public static final class Invalid extends RuntimeException {
        private final Reason reason;

        private Invalid(Reason reason) {
            this(reason, null);
        }

        private Invalid(Reason reason, Throwable cause) {
            super(cause);
            this.reason = reason;
        }

        /** 提供稳定分类，以便保留两版各自的错误编码。 */
        public Reason reason() {
            return reason;
        }
    }
}
