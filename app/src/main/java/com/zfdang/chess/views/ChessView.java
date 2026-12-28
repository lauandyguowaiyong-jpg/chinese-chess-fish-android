package com.zfdang.chess.views;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import androidx.annotation.NonNull;

import com.zfdang.chess.ChessApp;
import com.zfdang.chess.R;
import com.zfdang.chess.controllers.GameController;
import com.zfdang.chess.gamelogic.Board;
import com.zfdang.chess.gamelogic.Game;
import com.zfdang.chess.gamelogic.Move;
import com.zfdang.chess.gamelogic.Piece;
import com.zfdang.chess.gamelogic.Position;
import com.zfdang.chess.utils.ArrowShape;
import com.zfdang.chess.utils.DrawableUtil;

import java.util.List;

public class ChessView extends SurfaceView implements SurfaceHolder.Callback {
    public ChessViewThread thread;

    protected static class XYCoord {
        public int x;
        public int y;
        public XYCoord(int x, int y) { this.x = x; this.y = y; }
    }
    public Paint paint;

    public Bitmap ChessBoardBitmap;
    public Bitmap B_box, R_box, R_pot, B_pot;
    public Bitmap[] PieceBitmaps = new Bitmap[14];
    public Bitmap[] ChoiceBitmaps = new Bitmap[5];
    public Bitmap ThinkBitmap;
    final int MAX_SUGGESTED_MOVES = 5;

    public static final int BOARD_WIDTH = 1240;
    public static final int BOARD_HEIGHT = 1340;
    static final int BOARD_PIECE_SIZE = 110;
    static final int BOARD_X_OFFSET = 22;
    static final int BOARD_Y_OFFSET = 5;
    static final int BOARD_GRID_INTERVAL = 136;

    // M8: board flip flag (true = Black at bottom, Red at top)
    public volatile boolean isFlipped = false;

    public Rect srcBoardRect, destBoardRect;

    private final Rect tmpSrcRect = new Rect();
    private final Rect tmpDestRect = new Rect();
    private final Paint suggestionPaint = new Paint();
    private final Paint historyPaint = new Paint();
    private final Path arrowPath = new Path();
    private final ArrowShape arrowShape = new ArrowShape();
    public int Board_width, Board_height;
    public float scaleRatio;

    public GameController controller;

    public String[] thinkMood = new String[]{"😀", "🙂", "😶", "😣", "😵", "😭"};
    public int thinkIndex = 0;
    public int thinkFlag = 0;
    public String thinkContent = "😀·····";

    public ChessView(Context context, GameController controller) {
        super(context);
        this.controller = controller;
        getHolder().addCallback(this);
        initBitmaps();

        suggestionPaint.setStyle(Paint.Style.FILL);
        suggestionPaint.setAntiAlias(true);
        suggestionPaint.setColor(Color.GREEN);
        historyPaint.setStyle(Paint.Style.FILL);
        historyPaint.setAntiAlias(true);
    }

    public void initBitmaps() {
        ChessBoardBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.chessboard);
        srcBoardRect = new Rect(0, 0, ChessBoardBitmap.getWidth(), ChessBoardBitmap.getHeight());

        B_box = BitmapFactory.decodeResource(getResources(), R.drawable.b_box);
        R_box = BitmapFactory.decodeResource(getResources(), R.drawable.r_box);
        R_pot = BitmapFactory.decodeResource(getResources(), R.drawable.redpot);
        B_pot = BitmapFactory.decodeResource(getResources(), R.drawable.blackpot);

        PieceBitmaps[0] = BitmapFactory.decodeResource(getResources(), R.drawable.r_shuai);
        PieceBitmaps[1] = BitmapFactory.decodeResource(getResources(), R.drawable.r_shi);
        PieceBitmaps[2] = BitmapFactory.decodeResource(getResources(), R.drawable.r_xiang);
        PieceBitmaps[3] = BitmapFactory.decodeResource(getResources(), R.drawable.r_ma);
        PieceBitmaps[4] = BitmapFactory.decodeResource(getResources(), R.drawable.r_ju);
        PieceBitmaps[5] = BitmapFactory.decodeResource(getResources(), R.drawable.r_pao);
        PieceBitmaps[6] = BitmapFactory.decodeResource(getResources(), R.drawable.r_bing);
        PieceBitmaps[7] = BitmapFactory.decodeResource(getResources(), R.drawable.b_jiang);
        PieceBitmaps[8] = BitmapFactory.decodeResource(getResources(), R.drawable.b_shi);
        PieceBitmaps[9] = BitmapFactory.decodeResource(getResources(), R.drawable.b_xiang);
        PieceBitmaps[10] = BitmapFactory.decodeResource(getResources(), R.drawable.b_ma);
        PieceBitmaps[11] = BitmapFactory.decodeResource(getResources(), R.drawable.b_ju);
        PieceBitmaps[12] = BitmapFactory.decodeResource(getResources(), R.drawable.b_pao);
        PieceBitmaps[13] = BitmapFactory.decodeResource(getResources(), R.drawable.b_zu);

        ChoiceBitmaps[0] = BitmapFactory.decodeResource(getResources(), R.drawable.digit1);
        ChoiceBitmaps[1] = BitmapFactory.decodeResource(getResources(), R.drawable.digit2);
        ChoiceBitmaps[2] = BitmapFactory.decodeResource(getResources(), R.drawable.digit3);
        ChoiceBitmaps[3] = BitmapFactory.decodeResource(getResources(), R.drawable.digit4);
        ChoiceBitmaps[4] = BitmapFactory.decodeResource(getResources(), R.drawable.digit5);

        ThinkBitmap = DrawableUtil.drawableToBitmap(ChessApp.getContext().getDrawable(R.drawable.intelligence));
    }

    private void drawBitmap(Canvas canvas, Bitmap bitmap, Rect dest) {
        tmpSrcRect.set(0, 0, bitmap.getWidth(), bitmap.getHeight());
        canvas.drawBitmap(bitmap, tmpSrcRect, dest, null);
    }

    public void Draw(Canvas canvas) {
        Game game = controller.game;
        if (canvas == null || game == null || destBoardRect == null) {
            return;
        }
        canvas.drawBitmap(ChessBoardBitmap, srcBoardRect, destBoardRect, null);
        Board board = game.currentBoard;
        showControllerState(canvas);

        for (int x = 0; x < Board.BOARD_PIECE_WIDTH; x++) {
            for (int y = 0; y < Board.BOARD_PIECE_HEIGHT; y++) {
                int piece = board.getPieceByPosition(x, y);
                if (Piece.isValid(piece)) {
                    drawBitmap(canvas, PieceBitmaps[piece - 1], getDestRect(x, y, tmpDestRect));
                }
            }
        }

        Position startPos = game.startPos;
        if (startPos != null) {
            int piece = board.getPieceByPosition(startPos);
            if (Piece.isValid(piece)) {
                drawBitmap(canvas, Piece.isRed(piece) ? R_box : B_box, getDestRect(startPos.x, startPos.y, tmpDestRect));
                Bitmap pot = Piece.isRed(piece) ? R_pot : B_pot;
                for (Position pos : game.possibleToPositions) {
                    drawBitmap(canvas, pot, getDestRect(pos.x, pos.y, tmpDestRect));
                }
            }
        }

        if (game.history.size() > 0) {
            DrawMoveHistory(canvas, game);
        }

        List<Move> suggestedMoves = game.suggestedMoves;
        for (int i = 0; i < suggestedMoves.size() && i < MAX_SUGGESTED_MOVES; i++) {
            Move move = suggestedMoves.get(i);
            DrawArrow(canvas, getCoordByPosition(move.fromPosition), getCoordByPosition(move.toPosition),
                    suggestionPaint, ChoiceBitmaps[i]);
        }
    }

    private void showControllerState(Canvas canvas) {
        int targetSize = Scale(30);
        int xOffset = Scale(BOARD_GRID_INTERVAL * 4 + 45);
        tmpDestRect.set(destBoardRect.centerX() - targetSize + xOffset, destBoardRect.centerY() - targetSize,
                destBoardRect.centerX() + targetSize + xOffset, destBoardRect.centerY() + targetSize);
        Bitmap bitmap;
        if (controller.isRedTurn()) {
            bitmap = PieceBitmaps[0];
        } else if (controller.isBlackTurn()) {
            bitmap = PieceBitmaps[7];
        } else {
            bitmap = ThinkBitmap;
        }
        drawBitmap(canvas, bitmap, tmpDestRect);
    }

    private void DrawMoveHistory(Canvas canvas, Game game) {
        int num_of_history_moves = 2;
        if (controller.settings != null) {
            num_of_history_moves = controller.settings.getHistory_moves();
        }
        List<Game.HistoryRecord> history = game.history;
        int size = history.size();
        for (int i = size - 1; i >= 0 && i >= size - num_of_history_moves; i--) {
            Game.HistoryRecord record = history.get(i);
            historyPaint.setColor(Piece.isRed(record.move.piece) ? Color.RED : Color.BLACK);
            int idx = (size - 1 - i);
            historyPaint.setAlpha(Math.max(0, 220 - idx * 40));
            DrawArrow(canvas, getCoordByPosition(record.move.fromPosition),
                    getCoordByPosition(record.move.toPosition), historyPaint, null);
        }
    }

    void DrawArrow(Canvas canvas, XYCoord crd0, XYCoord crd1, Paint p, Bitmap bitmap) {
        arrowPath.reset();
        arrowShape.getTransformedPath(arrowPath, crd0.x, crd0.y, crd1.x, crd1.y);
        canvas.drawPath(arrowPath, p);

        if (bitmap != null) {
            int offset_to_endpos = 80;
            int width_of_bitmap = 80;
            XYCoord crd3 = new XYCoord(0, 0);
            int dx = crd1.x - crd0.x;
            int dy = crd1.y - crd0.y;
            int d = Math.max(1, (int) Math.sqrt(dx * dx + dy * dy));
            crd3.x = crd1.x - offset_to_endpos * dx / d;
            crd3.y = crd1.y - offset_to_endpos * dy / d;

            XYCoord crd4 = new XYCoord((crd0.x * 2 + crd1.x * 3) / 5, (crd0.y * 2 + crd1.y * 3) / 5);
            int d3 = (crd3.x - crd1.x) * (crd3.x - crd1.x) + (crd3.y - crd1.y) * (crd3.y - crd1.y);
            int d4 = (crd4.x - crd1.x) * (crd4.x - crd1.x) + (crd4.y - crd1.y) * (crd4.y - crd1.y);
            XYCoord crd = d3 < d4 ? crd3 : crd4;

            int sx = Math.max(1, bitmap.getWidth());
            int sy = bitmap.getHeight();
            int nx = width_of_bitmap / 2;
            int ny = nx * sy / sx / 2;
            tmpDestRect.set(crd.x - nx, crd.y - ny, crd.x + nx, crd.y + ny);
            drawBitmap(canvas, bitmap, tmpDestRect);
        }
    }

    public int Scale(int x) {
        return (int) (x * scaleRatio);
    }

    private int drawX(int x) {
        return isFlipped ? (Board.BOARD_PIECE_WIDTH - 1 - x) : x;
    }

    private int drawY(int y) {
        return isFlipped ? (Board.BOARD_PIECE_HEIGHT - 1 - y) : y;
    }

    @NonNull
    private Rect getDestRect(int x, int y, @NonNull Rect out) {
        int gx = drawX(x);
        int gy = drawY(y);
        out.set(Scale(gx * BOARD_GRID_INTERVAL + BOARD_X_OFFSET),
                Scale(gy * BOARD_GRID_INTERVAL + BOARD_Y_OFFSET),
                Scale(gx * BOARD_GRID_INTERVAL + BOARD_X_OFFSET + BOARD_PIECE_SIZE),
                Scale(gy * BOARD_GRID_INTERVAL + BOARD_Y_OFFSET + BOARD_PIECE_SIZE));
        return out;
    }

    public XYCoord getCoordByPosition(Position pos) {
        int half = BOARD_PIECE_SIZE / 2;
        int gx = drawX(pos.x);
        int gy = drawY(pos.y);
        return new XYCoord(Scale(gx * BOARD_GRID_INTERVAL + BOARD_X_OFFSET + half),
                Scale(gy * BOARD_GRID_INTERVAL + BOARD_Y_OFFSET + half));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        Board_width = MeasureSpec.getSize(widthMeasureSpec);
        Board_height = Board_width * BOARD_HEIGHT / BOARD_WIDTH;
        scaleRatio = (float) Board_width / BOARD_WIDTH;
        destBoardRect = new Rect(0, 0, Board_width, Board_height);
        setMeasuredDimension(Board_width, Board_height);
    }

    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    public void surfaceCreated(SurfaceHolder holder) {
        stopDrawThread();
        this.thread = new ChessViewThread(holder);
        this.thread.start();
    }

    public void surfaceDestroyed(SurfaceHolder holder) {
        stopDrawThread();
    }

    private void stopDrawThread() {
        ChessViewThread t = this.thread;
        this.thread = null;
        if (t == null) return;
        t.running = false;
        t.interrupt();
    }

    public Position getPosByCoord(float x, float y) {
        if (scaleRatio <= 0f) return null;
        float vx = x / scaleRatio;
        float vy = y / scaleRatio;

        int gx = (int) ((vx - BOARD_X_OFFSET) / BOARD_GRID_INTERVAL);
        int gy = (int) ((vy - BOARD_Y_OFFSET) / BOARD_GRID_INTERVAL);

        if (gx < 0 || gx >= Board.BOARD_PIECE_WIDTH || gy < 0 || gy >= Board.BOARD_PIECE_HEIGHT) {
            return null;
        }
        int boardX = isFlipped ? (Board.BOARD_PIECE_WIDTH - 1 - gx) : gx;
        int boardY = isFlipped ? (Board.BOARD_PIECE_HEIGHT - 1 - gy) : gy;
        Rect rect = getDestRect(boardX, boardY, new Rect());
        if (rect.contains((int) x, (int) y)) {
            Log.d("ChessView", "getPosByCoord: " + boardX + ", " + boardY + " (flipped=" + isFlipped + ")");
            return new Position(boardX, boardY);
        }
        return null;
    }

    class ChessViewThread extends Thread {
        public int span = 100;
        public final SurfaceHolder surfaceHolder;
        volatile boolean running = true;

        public ChessViewThread(SurfaceHolder surfaceHolder) {
            super("ChessViewThread");
            this.surfaceHolder = surfaceHolder;
        }

        public void run() {
            while (running) {
                Canvas c = this.surfaceHolder.lockCanvas();
                if (c != null) {
                    try {
                        Draw(c);
                    } catch (Exception e) {
                        Log.e("ChessView", "Draw failed", e);
                    } finally {
                        try {
                            this.surfaceHolder.unlockCanvasAndPost(c);
                        } catch (IllegalStateException | IllegalArgumentException e) {
                            return;
                        }
                    }
                }
                try {
                    Thread.sleep(span);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }
}
