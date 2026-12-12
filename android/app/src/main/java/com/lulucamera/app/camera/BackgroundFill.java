package com.lulucamera.app.camera;

/**
 * 在掩码网格上用邻近背景估计角色轮廓外露出的部分。
 * 沿行列各扫描两次，代价只与网格像素数有关。旁人既不能被擦除，也不能作为填充颜色。
 */
public final class BackgroundFill {
    public static final byte TARGET = 1;
    public static final byte PROTECTED = 2;
    private static final byte MARGIN = 3;
    private static final byte OUTER_MARGIN = 4;
    private static final byte FEATHER = 5;

    private BackgroundFill() {}

    public static int[] patch(int[] colors, byte[] labels, int width, int height) {
        if (width <= 0 || height <= 0 || colors.length != width * height || labels.length != colors.length)
            throw new IllegalArgumentException("Invalid mask dimensions");
        byte[] mask = labels.clone();
        // 分割会漏掉几缕头发或鞋底。前两圈覆盖漏边，第三圈与原图渐变过渡。
        // 只从上一圈向空白扩展，不能跨过已标记的旁人。
        expand(mask, width, height, TARGET, MARGIN);
        expand(mask, width, height, MARGIN, OUTER_MARGIN);
        expand(mask, width, height, OUTER_MARGIN, FEATHER);
        int[] patch = new int[colors.length];
        int[] costs = new int[colors.length];
        for (int y = 0; y < height; y++)
            scan(colors, mask, y * width, 1, width, patch, costs);
        for (int x = 0; x < width; x++)
            scan(colors, mask, x, width, height, patch, costs);
        return patch;
    }

    private static void expand(byte[] mask, int width, int height, byte seed, byte ring) {
        for (int i = 0; i < mask.length; i++) {
            if (mask[i] != seed) continue;
            int x = i % width, y = i / width;
            for (int row = Math.max(0, y - 1); row <= Math.min(height - 1, y + 1); row++) {
                for (int col = Math.max(0, x - 1); col <= Math.min(width - 1, x + 1); col++) {
                    int j = row * width + col;
                    if (mask[j] == 0) mask[j] = ring;
                }
            }
        }
    }

    private static void scan(int[] colors, byte[] mask, int start, int step, int length,
                             int[] patch, int[] costs) {
        int left = -1;
        for (int right = 0; right <= length; right++) {
            if (right < length && mask[start + right * step] != 0) continue;
            if (left < 0 && right == length) return;
            if (right == left + 1) {
                left = right;
                continue;
            }
            // 当竖直方向横跨墙面和地面时，优先用同一行两侧的地面颜色。
            int penalty = left < 0 || right == length ? 64
                    : 16 + contrast(colors[start + left * step], colors[start + right * step]);
            for (int x = left + 1; x < right; x++) {
                int i = start + x * step;
                if (mask[i] == PROTECTED) continue;
                int color, d;
                if (left < 0 || right == length) {
                    int edge = left < 0 ? right : left;
                    color = colors[start + edge * step];
                    d = Math.abs(x - edge);
                } else {
                    color = blend(colors[start + left * step], colors[start + right * step],
                            right - x, x - left);
                    d = Math.min(x - left, right - x);
                }
                int cost = d * penalty;
                if (costs[i] != 0) color = blend(patch[i], color, cost, costs[i]);
                costs[i] = cost;
                patch[i] = (mask[i] == FEATHER ? 0x80000000 : 0xff000000) | (color & 0xffffff);
            }
            left = right;
        }
    }

    private static int contrast(int a, int b) {
        return Math.max(Math.abs((a >> 16 & 255) - (b >> 16 & 255)),
                Math.max(Math.abs((a >> 8 & 255) - (b >> 8 & 255)), Math.abs((a & 255) - (b & 255))));
    }

    private static int blend(int a, int b, int wa, int wb) {
        int s = wa + wb;
        int r = ((a >> 16 & 255) * wa + (b >> 16 & 255) * wb) / s;
        int g = ((a >> 8 & 255) * wa + (b >> 8 & 255) * wb) / s;
        int blue = ((a & 255) * wa + (b & 255) * wb) / s;
        return (r << 16) | (g << 8) | blue;
    }
}
