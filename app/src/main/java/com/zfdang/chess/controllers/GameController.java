package com.zfdang.chess.controllers;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.zfdang.chess.ChessApp;
import com.zfdang.chess.Settings;
import com.zfdang.chess.gamelogic.Board;
import com.zfdang.chess.gamelogic.Game;
import com.zfdang.chess.gamelogic.GameStatus;
import com.zfdang.chess.gamelogic.Move;
import com.zfdang.chess.gamelogic.Piece;
import com.zfdang.chess.gamelogic.Position;
import com.zfdang.chess.gamelogic.PvInfo;
import com.zfdang.chess.gamelogic.Rule;
import com.zfdang.chess.openbook.BHOpenBook;
import com.zfdang.chess.openbook.BookData;
import com.zfdang.chess.openbook.OpenBook;

import org.jetbrains.annotations.NotNull;
import org.petero.droidfish.player.ComputerPlayer;
import org.petero.droidfish.player.EngineListener;
import org.petero.droidfish.player.SearchListener;
import org.petero.droidfish.player.SearchRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class GameController implements EngineListener, SearchListener {
    public ComputerPlayer player = null;
    private String engineName = "pikafish";
    public String engineInfo;

    private final int random_before_max_rounds = 12;

    public Game game = null;
    private int searchId;
    private long searchStartTime;
    private long searchEndTime;

    public boolean isComputerPlaying = true;
    public boolean isAutoPlay = true;
    public boolean isShowTrends = false;

    private ControllerListener gui = null;
    protected volatile List<PvInfo> multiPVs = Collections.emptyList();
    protected List<PvInfo> suggestedPVs = Collections.emptyList();

    BHOpenBook bhBook = null;

    private static final String GAME_OVER_HINT = "对局已结束，可悔棋或开新局";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean closed = false;
    private final Object pvLock = new Object();

    // M8: remember which side was searching for bestmove so computer can play Red OR Black
    private volatile ControllerState bestMoveTurnState = ControllerState.WAITING_FOR_ENGINE;
    // M9/M11: expose last undone record for event logger & undo coaching hint
    public volatile Game.HistoryRecord lastUndoneRecord = null;
    public volatile String lastPlayedFenBefore = "";

    // v2.3: in-sandbox live Pikafish MultiPV analysis
    public interface SandboxPvCallback {
        void onResult(List<PvInfo> pvs);
    }
    private volatile SandboxPvCallback sandboxPvCallback = null;
    private volatile ControllerState preSandboxState = null;

    public void close() {
        synchronized (pvLock) {
            closed = true;
        }
        mainHandler.removeCallbacksAndMessages(null);
        if (player != null) player.close();
    }

    public volatile ControllerState state;
    public volatile ControllerState preEvalState;
    private volatile Board evalBoard = null;
    public Settings settings = null;

    public void toggleShowTrends() {
        isShowTrends = !isShowTrends;
    }

    enum ControllerState {
        IDLE,
        WAITING_FOR_USER,         // 红方走棋
        WAITING_FOR_USER_MULTIPV, // 寻求建议/多PV
        WAITING_FOR_ENGINE,       // 黑方走棋
        WAITING_FOR_ENGINE_BESTMV,// 电脑搜索最佳着法（支持红或黑）
        WAITING_FOR_ENGINE_MULTIPV,
        WAITING_FOR_EVAL,
        WAITING_FOR_SANDBOX_MULTIPV,
        MANUAL_MODE,
    }

    public boolean isNonGameMode() {
        return state == ControllerState.MANUAL_MODE;
    }

    GameController(ControllerListener listener, ComputerPlayer computerPlayer) {
        gui = listener;
        player = computerPlayer;
    }

    public GameController(ControllerListener cListener) {
        this(cListener, null);
        isComputerPlaying = true;
        isAutoPlay = true;
        searchId = 0;
        bhBook = new BHOpenBook(ChessApp.getContext());
        settings = new Settings(ChessApp.getContext());
        if (player == null) {
            player = new ComputerPlayer(this, this, this);
        }
        player.queueStartEngine(searchId++, engineName);
        startNewGame();
    }

    public boolean isHumanRed() {
        return settings == null || settings.getHuman_plays_red();
    }

    public boolean isComputerSideRed() {
        return isComputerPlaying && !isHumanRed();
    }

    public boolean isComputerTurn() {
        if (!isComputerPlaying) return false;
        return isHumanRed() ? isBlackTurn() : isRedTurn();
    }

    public List<PvInfo> getSuggestedPVsSnapshot() {
        List<PvInfo> s = suggestedPVs;
        if (s != null && !s.isEmpty()) return new ArrayList<>(s);
        synchronized (pvLock) {
            return new ArrayList<>(multiPVs);
        }
    }

    public synchronized void startNewGame() {
        Log.d("GameController", "New game (humanRed=" + isHumanRed() + ")");
        // Standard Xiangqi always starts with Red to move
        state = ControllerState.WAITING_FOR_USER;
        game = new Game(true);
        lastUndoneRecord = null;
        lastPlayedFenBefore = "";
        multiPVs = Collections.emptyList();
        suggestedPVs = Collections.emptyList();
        player.stopSearch();
        player.uciNewGame();
    }

    public synchronized void startFENGame(String fen) {
        Log.d("GameController", "New FEN game " + fen);
        Game tempGame = new Game(true);
        boolean result = tempGame.currentBoard.restoreFromFEN(fen);
        if (!result) {
            Log.e("GameController", "Failed to restore from FEN: " + fen);
            gui.onGameEvent(GameStatus.ILLEGAL, "无效的FEN串");
            return;
        }
        game = tempGame;
        state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
        game.clearHistory();
        game.startPos = null;
        game.endPos = null;
        lastUndoneRecord = null;
        gui.onGameEvent(GameStatus.UPDATEUI, "从FEN开局");
        player.stopSearch();
        player.uciNewGame();
    }

    public synchronized void toggleComputer() {
        isComputerPlaying = !isComputerPlaying;
    }

    public synchronized void toggleComputerAutoPlay() {
        isAutoPlay = !isAutoPlay;
    }

    public boolean isRedTurn() {
        return state == ControllerState.WAITING_FOR_USER;
    }

    public boolean isBlackTurn() {
        return state == ControllerState.WAITING_FOR_ENGINE;
    }

    public synchronized void setSatate(boolean isRedTurn) {
        state = isRedTurn ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
    }

    public synchronized boolean stepBack() {
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            gui.onGameEvent(GameStatus.ILLEGAL, "思考中，请稍候...");
            return false;
        }
        if (game.history.size() > 0) {
            Game.HistoryRecord record = game.undoMove();
            lastUndoneRecord = record;
            setSatate(record.isRedMove);
            gui.onGameEvent(GameStatus.MOVE, "已悔棋：" + record.chsString);
            return true;
        } else {
            gui.onGameEvent(GameStatus.ILLEGAL, "无棋可悔");
            return false;
        }
    }

    public synchronized void computerForward() {
        if (closed) return;
        if (game.isGameOver) {
            gui.onGameEvent(GameStatus.ILLEGAL, GAME_OVER_HINT);
            return;
        }
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            gui.onGameEvent(GameStatus.ILLEGAL, "思考中，请稍候...");
            return;
        }
        if (isComputerPlaying && !isComputerTurn()) {
            gui.onGameEvent(GameStatus.ILLEGAL, isHumanRed() ? "当前轮到你（红方）走棋" : "当前轮到你（黑方）走棋");
            return;
        }

        boolean redToMove = isRedTurn();
        if (settings.getOpenbook()) {
            gui.onGameEvent(GameStatus.UPDATEUI, "参照开局棋谱中...");
            long vkey = game.currentBoard.getZobrist(redToMove);
            List<BookData> bookData = bhBook.query(vkey, redToMove, OpenBook.SortRule.BEST_SCORE);
            if (bookData != null && bookData.size() > 0) {
                int idx = 0;
                if (game.currentBoard.rounds <= random_before_max_rounds && settings.getRandom_move()) {
                    idx = (int) (Math.random() * bookData.size());
                }
                computerMovePiece(bookData.get(idx).getMove());
                return;
            }
        }

        gui.onGameEvent(GameStatus.UPDATEUI, settings.getGo_infinite() ? "无限思考中，可点闪电出着" : "电脑思考中...");
        bestMoveTurnState = state;
        state = ControllerState.WAITING_FOR_ENGINE_BESTMV;
        queueSearch(settings.getRandom_move() ? 3 : 1);
    }

    public synchronized void computerAskForMultiPV() {
        if (state == ControllerState.WAITING_FOR_ENGINE_MULTIPV || state == ControllerState.WAITING_FOR_ENGINE_BESTMV) {
            gui.onGameEvent(GameStatus.ILLEGAL, "思考中，请稍候...");
            return;
        }
        if (isComputerPlaying && !isComputerTurn()) {
            boolean result = stepBack();
            if (!result) {
                gui.onGameEvent(GameStatus.ILLEGAL, "当前无可变化步");
                return;
            }
        }
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            gui.onGameEvent(GameStatus.ILLEGAL, "当前状态暂不支持变着");
            return;
        }
        gui.onGameEvent(GameStatus.UPDATEUI, "搜索备选变化中...");
        bestMoveTurnState = state;
        state = ControllerState.WAITING_FOR_ENGINE_MULTIPV;
        multiPVs = Collections.emptyList();
        queueSearch(3);
    }

    public synchronized void playerAskForHelp() {
        if (state == ControllerState.WAITING_FOR_SANDBOX_MULTIPV) {
            ControllerState restore = preSandboxState;
            SandboxPvCallback cb = sandboxPvCallback;
            sandboxPvCallback = null;
            preSandboxState = null;
            if (restore != null) {
                state = restore;
            } else if (game != null && game.currentBoard != null) {
                state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
            }
            List<PvInfo> snapshot = multiPVs;
            if (snapshot == null || snapshot.isEmpty()) {
                ArrayList<Move> moves = new ArrayList<>();
                Move fallback = new Move(new Board());
                if (bestMove != null && fallback.fromUCCIString(bestMove)) {
                    moves.add(fallback);
                    snapshot = Collections.singletonList(new PvInfo(0, 0, 0, 0, 0, 0, 0, 0, false, false, false, moves));
                } else {
                    snapshot = Collections.emptyList();
                }
            }
            final List<PvInfo> finalSnapshot = new ArrayList<>(snapshot);
            if (cb != null) {
                gui.runOnUIThread(() -> {
                    if (!closed) cb.onResult(finalSnapshot);
                });
            }
        } else if (state == ControllerState.WAITING_FOR_USER_MULTIPV) {
            gui.onGameEvent(GameStatus.ILLEGAL, "正在分析推荐走法，请稍候...");
            return;
        }
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            gui.onGameEvent(GameStatus.ILLEGAL, "轮到走棋时方可请求建议");
            return;
        }
        gui.onGameEvent(GameStatus.UPDATEUI, "正在计算 3 路推荐变化...");
        bestMoveTurnState = state;
        state = ControllerState.WAITING_FOR_USER_MULTIPV;
        multiPVs = Collections.emptyList();
        queueSearch(3);
    }

    public synchronized void analyzeBoardMultiPV(Board targetBoard, int numPV, SandboxPvCallback callback) {
        if (closed || player == null || targetBoard == null || callback == null) return;
        if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV || state == ControllerState.WAITING_FOR_USER_MULTIPV || state == ControllerState.WAITING_FOR_ENGINE_MULTIPV) {
            player.stopSearch();
        }
        if (state == ControllerState.WAITING_FOR_EVAL) {
            preSandboxState = preEvalState != null ? preEvalState : (game != null && game.currentBoard != null && game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE);
        } else if (state != ControllerState.WAITING_FOR_SANDBOX_MULTIPV) {
            preSandboxState = state;
        }
        sandboxPvCallback = callback;
        state = ControllerState.WAITING_FOR_SANDBOX_MULTIPV;
        multiPVs = Collections.emptyList();
        Board copy = new Board(targetBoard);
        SearchRequest sr = SearchRequest.searchRequest(
                searchId++,
                copy,
                new ArrayList<>(),
                new Board(copy),
                null,
                false,
                engineName,
                Math.max(1, Math.min(3, numPV)));
        player.queueSearchRequest(sr);
    }

    public synchronized void cancelSandboxAnalysis() {
        if (state == ControllerState.WAITING_FOR_SANDBOX_MULTIPV) {
            sandboxPvCallback = null;
            if (player != null) player.stopSearch();
            if (preSandboxState != null) {
                state = preSandboxState;
                preSandboxState = null;
            } else if (game != null && game.currentBoard != null) {
                state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
            }
        }
    }

    private void queueSearch(int numPV) {
        searchStartTime = System.currentTimeMillis();
        Board startBoard = game.history.isEmpty() ? game.currentBoard : game.history.get(0).move.board;
        SearchRequest sr = SearchRequest.searchRequest(
                searchId++,
                startBoard,
                game.getMoveList(),
                new Board(game.currentBoard),
                null,
                false,
                engineName,
                numPV);
        player.queueSearchRequest(sr);
    }

    public synchronized void evalCurrentBoard() {
        if (!(state == ControllerState.WAITING_FOR_USER || state == ControllerState.WAITING_FOR_ENGINE)) {
            return;
        }
        preEvalState = state;
        state = ControllerState.WAITING_FOR_EVAL;
        searchStartTime = System.currentTimeMillis();
        Board board = game.currentBoard;
        evalBoard = board;
        SearchRequest sr = SearchRequest.evalRequest(searchId++, board, engineName);
        player.queueSearchRequest(sr);
    }

    public void touchPosition(@NotNull Position pos) {
        if (game.startPos == null) {
            if (Piece.isValid(game.currentBoard.getPieceByPosition(pos))) {
                game.setStartPos(pos);
                gui.onGameEvent(GameStatus.SELECT, "选择棋子");
            }
        } else {
            if (game.startPos.equals(pos)) {
                game.clearStartPos();
                gui.onGameEvent(GameStatus.SELECT, "取消选择棋子");
                return;
            }
            Move tempMove = new Move(game.startPos, pos, game.currentBoard);
            if (Rule.isValidMove(tempMove, game.currentBoard)) {
                game.setEndPos(pos);
                if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
                    gui.onGameEvent(GameStatus.ILLEGAL, "思考中，请稍候...");
                    game.startPos = null;
                    game.endPos = null;
                    return;
                }
                int piece = game.currentBoard.getPieceByPosition(game.startPos);
                if (state == ControllerState.WAITING_FOR_USER && !Piece.isRed(piece)) {
                    gui.onGameEvent(GameStatus.ILLEGAL, "当前轮到红方走棋");
                    game.startPos = null;
                    game.endPos = null;
                    return;
                } else if (state == ControllerState.WAITING_FOR_ENGINE && Piece.isRed(piece)) {
                    gui.onGameEvent(GameStatus.ILLEGAL, "当前轮到黑方走棋");
                    game.startPos = null;
                    game.endPos = null;
                    return;
                }
                doMoveAndUpdateStatus(null);
            } else {
                game.startPos = null;
                gui.onGameEvent(GameStatus.ILLEGAL, "非法走法");
            }
        }
    }

    public void stopSearchNow() {
        if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV || state == ControllerState.WAITING_FOR_ENGINE_MULTIPV) {
            player.stopSearch();
            gui.onGameEvent(GameStatus.SELECT, "正在立即出着...");
        } else if (state == ControllerState.WAITING_FOR_USER_MULTIPV) {
            player.stopSearch();
            gui.onGameEvent(GameStatus.SELECT, "正在整理推荐变化...");
        } else {
            gui.onGameEvent(GameStatus.ILLEGAL, "当前没有进行中的计算");
        }
    }

    public void applyEngineSetting() {
        Map<String, String> uciOptions = new HashMap<>();
        uciOptions.put("Hash", String.valueOf(settings.getHash_size()));
        player.setUCIOptions(uciOptions);
    }

    public void computerMovePiece(String bestmove) {
        Move move = new Move(game.currentBoard);
        if (move.fromUCCIString(bestmove)) {
            game.setStartPos(move.fromPosition);
            game.setEndPos(move.toPosition);
            doMoveAndUpdateStatus(null);
        } else {
            Log.e("GameController", "Invalid move: " + bestmove);
            gui.onGameEvent(GameStatus.LOSE, "无路可走");
        }
    }

    public void processMultiPVInfos(String bestmove) {
        if (closed) return;
        List<PvInfo> snapshot = multiPVs;
        if (snapshot.isEmpty()) {
            Move m = new Move(game.currentBoard);
            if (!m.fromUCCIString(bestmove)) {
                gui.onGameEvent(GameStatus.LOSE, "无路可走");
                return;
            }
            ArrayList<Move> moves = new ArrayList<>();
            moves.add(m);
            snapshot = Collections.singletonList(new PvInfo(0, 0, 0, 0, 0, 0, 0, 0, false, false, false, moves));
        }
        suggestedPVs = snapshot;
        game.generateSuggestedMoves(snapshot);
        gui.onGameEvent(GameStatus.MULTIPV, "已生成推荐变化，可点编号或点「推演」逐步观看：");
    }

    public void selectMultiPV(int index) {
        List<PvInfo> snapshot = suggestedPVs;
        if (index < 0 || index >= snapshot.size()) return;
        Move move = game.getSuggestedMove(index);
        if (move != null) {
            game.clearSuggestedMoves();
            game.startPos = move.fromPosition;
            game.endPos = move.toPosition;
            doMoveAndUpdateStatus(snapshot.get(index));
        }
    }

    public void doMoveAndUpdateStatus(PvInfo pvinfo) {
        if (state != ControllerState.WAITING_FOR_USER && state != ControllerState.WAITING_FOR_ENGINE) {
            return;
        }
        if (game.isGameOver) {
            gui.onGameEvent(GameStatus.ILLEGAL, GAME_OVER_HINT);
            game.clearStartPos();
            game.endPos = null;
            return;
        }
        int piece = game.currentBoard.getPieceByPosition(game.startPos);
        if (Piece.isRed(piece) != isRedTurn()) {
            gui.onGameEvent(GameStatus.ILLEGAL, isRedTurn() ? "当前轮到红方走棋" : "当前轮到黑方走棋");
            game.startPos = null;
            game.endPos = null;
            return;
        }

        lastPlayedFenBefore = game.currentBoard != null ? game.currentBoard.toFENString() : "";
        game.movePiece();
        toggleTurn();
        GameStatus status = game.updateGameStatus();
        game.clearSuggestedMoves();

        if (status == GameStatus.CHECKMATE) {
            gui.onGameEvent(GameStatus.CHECKMATE, game.isStalemate ? "困毙！" : "将死！");
            return;
        } else if (status == GameStatus.CHECK) {
            gui.onGameEvent(GameStatus.CHECK, "将军！");
        } else if (pvinfo != null && pvinfo.pv != null && pvinfo.pv.size() > 1) {
            Board b = new Board(game.currentBoard);
            ArrayList<Move> moves = pvinfo.pv;
            StringBuilder desc = new StringBuilder("预计后续：");
            for (int i = 1; i < moves.size() && i <= 4; i++) {
                Move m = moves.get(i);
                m.setBoard(b);
                b.doMove(m);
                desc.append(m.getChsString()).append(" ");
            }
            gui.onGameEvent(GameStatus.MOVE, desc.toString().trim());
        } else {
            gui.onGameEvent(GameStatus.MOVE, game.getLastMoveDesc());
        }

        evalCurrentBoard();
    }

    protected void toggleTurn() {
        if (state == ControllerState.WAITING_FOR_USER) state = ControllerState.WAITING_FOR_ENGINE;
        else if (state == ControllerState.WAITING_FOR_ENGINE) state = ControllerState.WAITING_FOR_USER;
    }

    @Override
    public void reportEngineError(String errMsg) {
        if (closed) return;
        mainHandler.post(() -> {
            if (closed) return;
            if (state == ControllerState.WAITING_FOR_EVAL) state = preEvalState;
            else if (state != ControllerState.MANUAL_MODE && game != null && game.currentBoard != null)
                state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
            gui.onGameEvent(GameStatus.ILLEGAL, "引擎已停止，请重新走子或开新局");
        });
    }

    @Override
    public void notifyEngineName(String engineName) {
        this.engineInfo = engineName;
    }

    @Override public void notifyDepth(int id, int depth) {}
    @Override public void notifyCurrMove(int id, Board board, Move m, int moveNr) {}

    @Override
    public void notifyPV(int id, Board board, ArrayList<PvInfo> pvInfos, Move ponderMove) {
        if (closed) return;
        synchronized (pvLock) {
            if (closed) return;
            multiPVs = Collections.unmodifiableList(new ArrayList<>(pvInfos));
        }
    }

    @Override public void notifyStats(int id, long nodes, int nps, long tbHits, int hash, int time, int seldepth) {}
    @Override public void notifyBookInfo(int id, String bookInfo, ArrayList<Move> moveList, String eco, int distToEcoTree) {}

    @Override
    public void notifySearchResult(int searchId, String bestMove, String nextPonderMove) {
        if (closed) return;
        searchEndTime = System.currentTimeMillis();

        if (state == ControllerState.WAITING_FOR_SANDBOX_MULTIPV) {
            ControllerState restore = preSandboxState;
            SandboxPvCallback cb = sandboxPvCallback;
            sandboxPvCallback = null;
            preSandboxState = null;
            if (restore != null) {
                state = restore;
            } else if (game != null && game.currentBoard != null) {
                state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
            }
            List<PvInfo> snapshot = multiPVs;
            if (snapshot == null || snapshot.isEmpty()) {
                ArrayList<Move> moves = new ArrayList<>();
                Move fallback = new Move(new Board());
                if (bestMove != null && fallback.fromUCCIString(bestMove)) {
                    moves.add(fallback);
                    snapshot = Collections.singletonList(new PvInfo(0, 0, 0, 0, 0, 0, 0, 0, false, false, false, moves));
                } else {
                    snapshot = Collections.emptyList();
                }
            }
            final List<PvInfo> finalSnapshot = new ArrayList<>(snapshot);
            if (cb != null) {
                gui.runOnUIThread(() -> {
                    if (!closed) cb.onResult(finalSnapshot);
                });
            }
        } else if (state == ControllerState.WAITING_FOR_USER_MULTIPV) {
            state = bestMoveTurnState;
            gui.runOnUIThread(() -> processMultiPVInfos(bestMove));
        } else if (state == ControllerState.WAITING_FOR_ENGINE_MULTIPV) {
            state = bestMoveTurnState;
            gui.runOnUIThread(() -> processMultiPVInfos(bestMove));
        } else if (state == ControllerState.WAITING_FOR_ENGINE_BESTMV) {
            state = bestMoveTurnState;
            List<PvInfo> snapshot = multiPVs;
            if (settings != null && settings.getRandom_move() && !snapshot.isEmpty() && game.currentBoard.rounds <= random_before_max_rounds) {
                int idx = (int) (Math.random() * snapshot.size());
                PvInfo picked = snapshot.get(idx);
                if (picked != null && picked.pv != null && !picked.pv.isEmpty()) {
                    String randomMove = picked.pv.get(0).getUCCIString();
                    gui.runOnUIThread(() -> computerMovePiece(randomMove));
                    return;
                }
            }
            gui.runOnUIThread(() -> computerMovePiece(bestMove));
        }
    }

    @Override
    public void notifyEvalResult(int searchId, float eval) {
        if (closed) return;
        Board evaluated = evalBoard;
        ControllerState restore = preEvalState;
        if (restore != null) state = restore;
        gui.runOnUIThread(() -> {
            if (closed) return;
            if (evaluated != null) evaluated.score = eval;
            gui.onGameEvent(GameStatus.UPDATEUI);
        });
        if (isAutoPlay && isComputerTurn()) {
            mainHandler.postDelayed(() -> {
                if (!closed && isAutoPlay && isComputerTurn()) {
                    computerForward();
                }
            }, 450);
        }
    }

    @Override public void notifyEngineInitialized() {}

    public void swapSides() {
        if (settings != null) {
            settings.setHuman_plays_red(!settings.getHuman_plays_red());
            settings.saveSettings();
        }
    }

    public int getMultiPVSize() {
        return suggestedPVs.size();
    }

    public void saveGameStatus() {
        try {
            game.saveToFile(ChessApp.getContext());
        } catch (IOException e) {
            Log.e("GameController", "Failed to save game status: " + e);
        }
    }

    public void loadGameStatus() {
        try {
            game = Game.loadFromFile(ChessApp.getContext());
            state = game.currentBoard.bRedGo ? ControllerState.WAITING_FOR_USER : ControllerState.WAITING_FOR_ENGINE;
        } catch (IOException | ClassNotFoundException e) {
            Log.e("GameController", "Failed to load game status: " + e);
        }
    }
}
