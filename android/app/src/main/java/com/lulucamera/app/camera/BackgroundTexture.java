package com.lulucamera.app.camera;

import java.util.Arrays;

/**
 * 补色图提供明暗与颜色，纹理由附近干净的背景块提供。按块匹配，逐像素合成，
 * 不把低分辨率掩码直接放大成照片，也不拿其他人的图像补背景。
 */
public final class BackgroundTexture {
    private static final int TILE = 6;
    private static final int[] DX = {-1, 1, 0, 0, -1, 1, -1, 1};
    private static final int[] DY = {0, 0, -1, 1, -1, -1, 1, 1};

    private BackgroundTexture() {}

    /** src 和 out 是同尺寸的 ARGB 像素。out 中掩码以外的位置保持全透明。 */
    public static void restore(int[] src, int[] out, int w, int h, byte[] labels,
                               int[] patch, int mw, int mh) {
        if (mw < 1 || mh < 1 || mw > w || mh > h || src == out ||
                src.length < w * h || out.length < w * h ||
                labels.length != mw * mh || patch.length != labels.length)
            throw new IllegalArgumentException("Invalid texture dimensions");
        Arrays.fill(out, 0, w * h, 0);
        int cols = (mw + TILE - 1) / TILE, rows = (mh + TILE - 1) / TILE;
        int[] colors = new int[cols * rows];
        // 只允许完整、四周有留白的纯背景块作为来源。
        for (int gy = 0; gy + TILE <= mh; gy += TILE) {
            for (int gx = 0; gx + TILE <= mw; gx += TILE) {
                if (!clean(labels, patch, gx, gy, mw, mh)) continue;
                colors[gy / TILE * cols + gx / TILE] = mean(src, w, gx * w / mw,
                        gy * h / mh, (gx + TILE) * w / mw, (gy + TILE) * h / mh);
            }
        }
        for (int gy = 0; gy < mh; gy += TILE) {
            for (int gx = 0; gx < mw; gx += TILE) {
                int ex = Math.min(mw, gx + TILE), ey = Math.min(mh, gy + TILE);
                int sample = 0;
                for (int j = gy; j < ey && sample == 0; j++)
                    for (int i = gx; i < ex; i++) {
                        sample = patch[j * mw + i];
                        if (sample != 0) break;
                    }
                if (sample == 0) continue;
                int donor = nearest(colors, cols, rows, gx / TILE, gy / TILE, sample);
                int sx = donor < 0 ? 0 : (donor % cols * TILE) * w / mw;
                int sy = donor < 0 ? 0 : (donor / cols * TILE) * h / mh;
                // 取整后的相邻块可相差一个像素，避免最后一行 / 列越界。
                int tx = gx * w / mw, ty = gy * h / mh;
                int offset = (sy - ty) * w + sx - tx;
                int base = donor < 0 ? 0 : colors[donor];
                for (int iy = gy; iy < ey; iy++) {
                    int y0 = iy * h / mh, y1 = (iy + 1) * h / mh;
                    for (int ix = gx; ix < ex; ix++) {
                        int index = iy * mw + ix;
                        int color = patch[index];
                        if (color == 0 || labels[index] == BackgroundFill.PROTECTED) continue;
                        int x0 = ix * w / mw, x1 = (ix + 1) * w / mw;
                        int alpha = color >>> 24;
                        // 发丝、指尖和衣服的过渡色只占几个像素。按小格联合判断，
                        // 避免逐像素半透明混合把同一条轮廓重新叠回背景。
                        if (labels[index] == 0 && !containsEdge(src, w, x0, y0, x1, y1, color)) continue;
                        for (int y = y0; y < y1; y++) {
                            int row = y * w;
                            for (int x = x0; x < x1; x++) {
                                int p = row + x;
                                int texture = donor < 0 ? 0 : src[p + offset];
                                out[p] = (alpha << 24) | channel(color, texture, base, 16) |
                                        channel(color, texture, base, 8) | channel(color, texture, base, 0);
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean containsEdge(int[] src, int w, int x0, int y0, int x1, int y1, int color) {
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++)
                if (contrast(src[y * w + x], color) > 10) return true;
        return false;
    }

    private static boolean clean(byte[] labels, int[] patch, int x, int y, int w, int h) {
        if (x < 1 || y < 1 || x + TILE >= w || y + TILE >= h) return false;
        for (int j = y - 1; j <= y + TILE; j++)
            for (int i = x - 1; i <= x + TILE; i++)
                if (labels[j * w + i] != 0 || patch[j * w + i] != 0) return false;
        return true;
    }

    private static int mean(int[] src, int w, int x0, int y0, int x1, int y1) {
        int r = 0, g = 0, b = 0;
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++) {
                int c = src[y * w + x];
                r += c >> 16 & 255;
                g += c >> 8 & 255;
                b += c & 255;
            }
        int count = (x1 - x0) * (y1 - y0);
        return 0xff000000 | ((r / count) << 16) | ((g / count) << 8) | (b / count);
    }

    private static int nearest(int[] colors, int w, int h, int x, int y, int estimated) {
        int best = 96, result = -1;
        for (int radius = 1; radius < Math.max(w, h) && radius * 2 < best; radius++) {
            for (int i = 0; i < DX.length; i++) {
                int px = x + DX[i] * radius, py = y + DY[i] * radius;
                if (px < 0 || py < 0 || px >= w || py >= h) continue;
                int index = py * w + px;
                int value = colors[index];
                if (value == 0) continue;
                int score = contrast(estimated, value) + 2 * radius;
                if (score < best) {
                    best = score;
                    result = index;
                }
            }
        }
        return result;
    }

    private static int channel(int color, int texture, int base, int shift) {
        int detail = (texture >> shift & 255) - (base >> shift & 255);
        int result = (color >> shift & 255) + Math.max(-28, Math.min(28, detail));
        return Math.max(0, Math.min(255, result)) << shift;
    }

    private static int contrast(int a, int b) {
        return Math.max(Math.abs((a >> 16 & 255) - (b >> 16 & 255)),
                Math.max(Math.abs((a >> 8 & 255) - (b >> 8 & 255)), Math.abs((a & 255) - (b & 255))));
    }
}
