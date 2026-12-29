package com.shakxam.chesshelper;

import android.graphics.Bitmap;
import android.graphics.Color;

public class ChessBoardDetector {

    public static class Board {
        public final int left;
        public final int top;
        public final int size;

        public Board(int left, int top, int size) {
            this.left = left;
            this.top = top;
            this.size = size;
        }

        public int squareSize() {
            return size / 8;
        }
    }

    public Board detect(Bitmap bitmap) {
        if (bitmap == null) {
            return null;
        }

        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int minDimension = Math.min(width, height);

        if (minDimension < 160) {
            return null;
        }

        /*
         * Work on a small number of board-size candidates.
         * The frame is already downscaled by CaptureService.
         */
        int minSize = Math.max(160, minDimension / 4);
        int maxSize = Math.min(
                Math.min(width, height),
                minDimension * 9 / 10
        );

        int candidates = 12;
        int sizeStep = Math.max(
                8,
                (maxSize - minSize) / Math.max(1, candidates - 1)
        );

        for (int boardSize = minSize;
             boardSize <= maxSize;
             boardSize += sizeStep) {

            int positionStep = Math.max(16, boardSize / 10);

            for (int top = 0;
                 top + boardSize <= height;
                 top += positionStep) {

                for (int left = 0;
                     left + boardSize <= width;
                     left += positionStep) {

                    if (looksLikeChessBoard(
                            bitmap,
                            left,
                            top,
                            boardSize)) {

                        return new Board(
                                left,
                                top,
                                boardSize
                        );
                    }
                }
            }
        }

        return null;
    }

    private boolean looksLikeChessBoard(
            Bitmap bitmap,
            int left,
            int top,
            int size) {

        int square = size / 8;

        if (square < 10) {
            return false;
        }

        int[] paritySum = new int[2];
        int[] parityCount = new int[2];
        int alternatingMatches = 0;
        int alternatingSamples = 0;

        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                int x = left + col * square + square / 2;
                int y = top + row * square + square / 2;

                if (x >= bitmap.getWidth()
                        || y >= bitmap.getHeight()) {
                    return false;
                }

                int current = brightness(bitmap.getPixel(x, y));
                int parity = (row + col) & 1;

                paritySum[parity] += current;
                parityCount[parity]++;

                if (col < 7) {
                    int nx = left + (col + 1) * square + square / 2;
                    int neighbour = brightness(bitmap.getPixel(nx, y));
                    if (Math.abs(current - neighbour) >= 22) {
                        alternatingMatches++;
                    }
                    alternatingSamples++;
                }

                if (row < 7) {
                    int ny = top + (row + 1) * square + square / 2;
                    int neighbour = brightness(bitmap.getPixel(x, ny));
                    if (Math.abs(current - neighbour) >= 22) {
                        alternatingMatches++;
                    }
                    alternatingSamples++;
                }
            }
        }

        double parityMean0 =
                (double) paritySum[0] / parityCount[0];
        double parityMean1 =
                (double) paritySum[1] / parityCount[1];
        double parityContrast = Math.abs(parityMean0 - parityMean1);

        double alternatingRatio =
                (double) alternatingMatches / alternatingSamples;

        /*
         * A real chessboard should have a consistent light/dark
         * checker pattern across the whole 8x8 grid, not merely
         * lots of random brightness changes.
         */
        return parityContrast >= 12.0
                && alternatingRatio >= 0.70;
    }

    private int brightness(int color) {
        int r = Color.red(color);
        int g = Color.green(color);
        int b = Color.blue(color);

        return (r * 299 + g * 587 + b * 114) / 1000;
    }
}
