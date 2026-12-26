package org.androiddaisyreader.base;

import android.media.MediaPlayer;

import org.androiddaisyreader.controller.AudioPlayerController;
import org.androiddaisyreader.model.Audio;
import org.androiddaisyreader.model.BookContext;
import org.androiddaisyreader.model.CurrentInformation;
import org.androiddaisyreader.model.DaisyBook;
import org.androiddaisyreader.model.DaisySnippet;
import org.androiddaisyreader.model.Navigable;
import org.androiddaisyreader.model.Navigator;
import org.androiddaisyreader.model.Part;
import org.androiddaisyreader.model.Section;
import org.androiddaisyreader.model.SkippableConfig;
import org.androiddaisyreader.model.Snippet;
import org.androiddaisyreader.apps.PrivateException;
import org.androiddaisyreader.sqlite.SQLiteCurrentInformationHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MVP パターンの Presenter。
 * 両Mode共通のナビゲーション・再生制御ロジックを持つ。
 * UI固有の処理は ReaderView インターフェース経由で委譲する。
 */
public class ReaderPresenter {

    private final ReaderView view;
    private final DaisyEbookReaderBaseMode baseMode;
    private final SQLiteCurrentInformationHelper sql;

    // --- 状態 ---
    private DaisyBook book;
    private Navigator navigator;
    private Navigator navigatorOfTableContents;
    private AudioPlayerController audioPlayer;
    private org.androiddaisyreader.player.AndroidAudioPlayer androidAudioPlayer;
    private MediaPlayer player;
    private CurrentInformation current;

    private String path;
    private boolean isFormat202;
    private List<String> listId;
    private List<Audio> listAudio;
    private int countAudio = 0;

    private boolean isFirstNext = false;
    private boolean isFirstPrevious = true;
    private boolean isEndOf = false;
    private boolean isRunnable = true;
    private boolean isPlaying = false;

    private int positionSection = 0;
    private int positionSentence = 0;
    private int time = -1;
    private int timePause = 0;

    // --- セクションデータ ---
    private List<String> listStringText = new ArrayList<>();
    /** TTSへ渡す文（旧かなづかいの場合は現代かなづかいへ変換済み。表示には使わない） */
    private List<String> listTtsText = new ArrayList<>();
    private final KyukanaTtsHelper kyukanaTts;
    private final StringBuilder kyukanaSample = new StringBuilder();
    private List<Integer> listTimeBegin = new ArrayList<>();
    private List<Integer> listTimeEnd = new ArrayList<>();
    private Map<String, List<Integer>> hashMapBegin = new LinkedHashMap<>();
    private Map<String, List<Integer>> hashMapEnd = new LinkedHashMap<>();

    private float playbackSpeed = 1.0f;

    public ReaderPresenter(ReaderView view, DaisyEbookReaderBaseMode baseMode,
                           SQLiteCurrentInformationHelper sql, String path, boolean isFormat202) {
        this(view, baseMode, sql, path, isFormat202, null, true);
    }

    public ReaderPresenter(ReaderView view, DaisyEbookReaderBaseMode baseMode,
                           SQLiteCurrentInformationHelper sql, String path, boolean isFormat202,
                           java.util.concurrent.ExecutorService dbExecutor) {
        this(view, baseMode, sql, path, isFormat202, dbExecutor, true);
    }

    public ReaderPresenter(ReaderView view, DaisyEbookReaderBaseMode baseMode,
                           SQLiteCurrentInformationHelper sql, String path, boolean isFormat202,
                           java.util.concurrent.ExecutorService dbExecutor,
                           boolean kyukanaEnabled) {
        this.view = view;
        this.baseMode = baseMode;
        this.sql = sql;
        this.path = path;
        this.isFormat202 = isFormat202;
        this.dbExecutor = dbExecutor;
        this.kyukanaTts = new KyukanaTtsHelper(kyukanaEnabled);
    }

    private final java.util.concurrent.ExecutorService dbExecutor;

    /**
     * DB更新をバックグラウンドで実行する（fire-and-forget）。
     */
    private void updateCurrentInformationAsync(final CurrentInformation info) {
        if (info == null) return;
        if (dbExecutor != null) {
            dbExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    sql.updateCurrentInformation(info);
                }
            });
        } else {
            sql.updateCurrentInformation(info);
        }
    }

    // ========================================================================
    // Getters (Activity側で必要な参照)
    // ========================================================================

    public DaisyBook getBook() { return book; }
    public Navigator getNavigator() { return navigator; }
    public Navigator getNavigatorOfTableContents() { return navigatorOfTableContents; }
    public MediaPlayer getPlayer() { return player; }
    public AudioPlayerController getAudioPlayer() { return audioPlayer; }
    public CurrentInformation getCurrent() { return current; }
    public void setCurrent(CurrentInformation current) { this.current = current; }
    public int getPositionSection() { return positionSection; }
    public int getPositionSentence() { return positionSentence; }
    public void setPositionSentence(int pos) { this.positionSentence = pos; }
    public boolean isEndOf() { return isEndOf; }
    public boolean isRunnable() { return isRunnable; }
    public void setRunnable(boolean runnable) { this.isRunnable = runnable; }
    public boolean isPlaying() { return isPlaying; }
    public void setPlaying(boolean playing) { this.isPlaying = playing; }
    public List<String> getListStringText() { return listStringText; }
    public List<String> getListTtsText() { return listTtsText; }
    public List<Integer> getListTimeBegin() { return listTimeBegin; }
    public List<Integer> getListTimeEnd() { return listTimeEnd; }
    public Map<String, List<Integer>> getHashMapBegin() { return hashMapBegin; }
    public Map<String, List<Integer>> getHashMapEnd() { return hashMapEnd; }
    public List<Audio> getListAudio() { return listAudio; }
    public int getCountAudio() { return countAudio; }
    public void setCountAudio(int count) { this.countAudio = count; }
    public String getPath() { return path; }
    public boolean isFormat202() { return isFormat202; }
    public int getTimePause() { return timePause; }
    public void setTimePause(int timePause) { this.timePause = timePause; }
    public boolean isFirstNext() { return isFirstNext; }
    public boolean isFirstPrevious() { return isFirstPrevious; }

    // ========================================================================
    // Package-private setters for testability
    // ========================================================================

    void setBook(DaisyBook book) { this.book = book; }
    void setNavigator(Navigator navigator) { this.navigator = navigator; }
    void setNavigatorOfTableContents(Navigator nav) { this.navigatorOfTableContents = nav; }
    void setAudioPlayerController(AudioPlayerController audioPlayer) { this.audioPlayer = audioPlayer; }
    void setPlayer(MediaPlayer player) { this.player = player; }

    /**
     * オーディオ再生速度を設定する。
     * @param speed 再生速度（1.0 = 通常速度）
     */
    public void setPlaybackSpeed(float speed) {
        this.playbackSpeed = speed;
        applyPlaybackSpeed();
        // AndroidAudioPlayerにも設定（セクション移動時のreset後も維持するため）
        if (androidAudioPlayer != null) {
            androidAudioPlayer.setPlaybackSpeed(speed);
        }
    }

    private void applyPlaybackSpeed() {
        if (player != null) {
            try {
                android.media.PlaybackParams params = player.getPlaybackParams();
                params.setSpeed(playbackSpeed);
                player.setPlaybackParams(params);
            } catch (Exception e) {
                // 一部の端末/状態ではsetPlaybackParamsが失敗する場合がある
            }
        }
    }

    // ========================================================================
    // openBook - 本を開く
    // ========================================================================

    public void openBook() {
        try {
            if (isFormat202) {
                book = baseMode.openBook202();
            } else {
                book = baseMode.openBook30();
                path = baseMode.getPathExactlyDaisy30(path);
                Navigator temp = createNavigator(book);
                listId = new ArrayList<>();
                while (temp.hasNext()) {
                    Section n = (Section) temp.next();
                    if (splitHref(n.getHref()).length > 1) {
                        listId.add(splitHref(n.getHref())[1]);
                    }
                }
            }

            initAudioPlayer(path);
            navigatorOfTableContents = createNavigator(book);
            navigator = navigatorOfTableContents;
            prepareKyukanaFromBook();
        } catch (PrivateException ex) {
            if (!view.isActivityFinishing()) {
                view.showErrorDialog(ex);
            }
        }
    }

    /**
     * Audio player の初期化。テスト時はオーバーライドまたはセッターで差し替え可能。
     */
    protected void initAudioPlayer(String path) throws PrivateException {
        BookContext bookContext = baseMode.getBookContext(path);
        androidAudioPlayer =
                new org.androiddaisyreader.player.AndroidAudioPlayer(bookContext);
        androidAudioPlayer.addCallbackListener(audioCallbackListener);
        audioPlayer = new AudioPlayerController(androidAudioPlayer);
        player = androidAudioPlayer.getCurrentPlayer();
    }

    /**
     * Navigator の生成。テスト時はオーバーライドで差し替え可能。
     */
    protected Navigator createNavigator(DaisyBook book) {
        return new Navigator(book);
    }

    // ========================================================================
    // readBook - 読書開始
    // ========================================================================

    public void readBook() {
        String section = "";
        current = sql.getCurrentInformation();
        String audioFileName = "";
        try {
            if (current != null && current.getActivity().equals(view.getActivityName())) {
                current.setAtTheEnd(false);
                updateCurrentInformationAsync(current);
            }
            if (current != null && !current.getActivity().equals(view.getActivityName())) {
                section = String.valueOf(current.getSection());
                time = current.getTime();
                audioFileName = current.getAudioName();
                positionSentence = 0;
                current.setActivity(view.getActivityName());
                updateCurrentInformationAsync(current);
            } else {
                // サブクラスでIntent情報を設定するためnullになる場合がある
                return;
            }
            if (section != null) {
                int countLoop = parseSectionSafely(section) - positionSection;
                Navigable n = getNavigable(countLoop);
                if (n instanceof Section) {
                    onNavigationNext((Section) n);
                }
                playBookmarkOfDaisy30(audioFileName);
            } else {
                togglePlay();
            }
        } catch (Exception e) {
            if (!view.isActivityFinishing()) {
                view.showErrorDialog(e);
            }
        }
    }

    /**
     * Intent情報からreadBookを実行する（onCreate用）
     */
    public void readBookFromIntent(String sectionStr, int intentTime, String audioFileName) {
        current = sql.getCurrentInformation();
        try {
            if (current != null && current.getActivity().equals(view.getActivityName())) {
                current.setAtTheEnd(false);
                updateCurrentInformationAsync(current);
            }
            if (current != null && !current.getActivity().equals(view.getActivityName())) {
                String section = String.valueOf(current.getSection());
                time = current.getTime();
                audioFileName = current.getAudioName();
                positionSentence = 0;
                current.setActivity(view.getActivityName());
                updateCurrentInformationAsync(current);
                sectionStr = section;
            } else {
                time = intentTime;
            }
            if (sectionStr != null) {
                int countLoop = parseSectionSafely(sectionStr) - positionSection;
                Navigable n = getNavigable(countLoop);
                if (n instanceof Section) {
                    onNavigationNext((Section) n);
                }
                playBookmarkOfDaisy30(audioFileName);
            } else {
                // 初回起動: 最初のセクションに移動して再生開始
                nextSection();
            }
        } catch (Exception e) {
            if (!view.isActivityFinishing()) {
                view.showErrorDialog(e);
            }
        }
    }

    // ========================================================================
    // ナビゲーション
    // ========================================================================

    public Navigable getNavigable(int countLoop) {
        Navigable n = null;
        if (countLoop >= 0) {
            n = nextSectionByCountLoop(countLoop);
        } else {
            n = previousSectionByCountLoop(Math.abs(countLoop));
        }
        return n;
    }

    private Navigable nextSectionByCountLoop(int countLoop) {
        Navigable n = null;
        for (int j = 0; j < countLoop; j++) {
            n = navigator.next();
            if (current != null && !current.getActivity().equals(view.getActivityName())) {
                n = navigator.next();
                isFirstPrevious = true;
                isFirstNext = false;
            }
            positionSection += 1;
        }
        return n;
    }

    private Navigable previousSectionByCountLoop(int countLoop) {
        Navigable n = null;
        for (int j = 0; j < countLoop; j++) {
            n = navigator.previous();
            if (current != null && !current.getActivity().equals(view.getActivityName())) {
                n = navigator.previous();
                isFirstPrevious = false;
                isFirstNext = true;
            }
            positionSection -= 1;
        }
        return n;
    }

    public void nextSection() {
        if (navigator.hasNext()) {
            positionSentence = 0;
            positionSection += 1;
            isEndOf = false;
            if (isReadAloudMode) {
                view.stopReadAloud();
            }
            Section section = (Section) navigator.next();
            onNavigationNext(section);
        } else {
            // 最後のセクション: 状態を変更せずダイアログのみ表示
            view.onReachedEndOfBook();
        }
    }

    public void previousSection() {
        if (navigator.hasPrevious()) {
            positionSentence = 0;
            positionSection -= 1;
            Section section = (Section) navigator.previous();
            onNavigationNext(section);
        } else {
            view.onReachedBeginOfBook();
        }
    }

    // ========================================================================
    // センテンス移動
    // ========================================================================

    public void nextSentence() {
        if (isReadAloudMode) {
            // TTS読み上げモード: 次のセンテンスを読み上げ
            view.stopReadAloud();
            if (positionSentence < listStringText.size() - 1) {
                positionSentence++;
                speakCurrentSentence();
            } else {
                nextSection();
            }
            return;
        }
        nextSentenceInternal();
    }

    public void previousSentence() {
        if (isReadAloudMode) {
            // TTS読み上げモード: 前のセンテンスを読み上げ
            view.stopReadAloud();
            if (positionSentence > 0) {
                positionSentence--;
                speakCurrentSentence();
            } else {
                previousSection();
            }
            return;
        }
        previousSentenceInternal();
    }

    private void nextSentenceInternal() {
        if (positionSentence < listStringText.size() - 1) {
            positionSentence++;
            player.seekTo(listTimeBegin.get(positionSentence));
            view.onSentenceChanged(positionSentence);
        } else {
            nextSection();
        }
    }

    private void previousSentenceInternal() {
        if (positionSentence > 0) {
            positionSentence--;
            player.seekTo(listTimeBegin.get(positionSentence));
            view.onSentenceChanged(positionSentence);
        } else {
            previousSection();
        }
    }

    // ========================================================================
    // 再生制御
    // ========================================================================

    public void playFileSegmentForDaisy30() {
        if (!isFormat202 && listAudio != null && listAudio.size() > countAudio) {
            countAudio++;
            if (countAudio < listAudio.size()) {
                audioPlayer.playFileSegment(listAudio.get(countAudio));
            } else {
                nextSection();
            }
        }
    }

    public void playBookmarkOfDaisy30(String audioFileName) {
        if (!isFormat202 && listAudio != null && !listAudio.isEmpty()) {
            for (int i = 0; i < listAudio.size(); i++) {
                Audio audio = listAudio.get(i);
                if (audio.getAudioFilename().equals(audioFileName)) {
                    countAudio = i;
                    audioPlayer.playFileSegment(audio);
                    break;
                }
            }
            if (time != -1) {
                player.seekTo(time);
                time = -1;
            }
            if (current != null) {
                updateCurrentInformationAsync(current);
                if (current.getPlaying()) {
                    setMediaPlay();
                } else {
                    setMediaPause();
                }
            }
        }
    }

    public void togglePlay() {
        if (isReadAloudMode) {
            if (isPlaying) {
                setMediaPause();
            } else {
                setMediaPlay();
            }
            return;
        }
        if (player != null && player.isPlaying()) {
            setMediaPause();
        } else {
            setMediaPlay();
        }
    }

    public void setMediaPlay() {
        if (isReadAloudMode) {
            // TTS読み上げモード: MediaPlayerではなくTTSで再生
            isRunnable = true;
            isPlaying = true;
            if (current != null) {
                current.setPlaying(true);
                updateCurrentInformationAsync(current);
            }
            view.showPlayingState();
            speakCurrentSentence();
            return;
        }
        if (player != null) {
            player.start();
            applyPlaybackSpeed();
            isRunnable = true;
            isPlaying = true;
            if (current != null) {
                current.setPlaying(true);
                updateCurrentInformationAsync(current);
            }
            view.showPlayingState();
        }
    }

    public void setMediaPause() {
        if (isReadAloudMode) {
            // TTS読み上げモード: TTSを一時停止
            view.stopReadAloud();
            isRunnable = false;
            isPlaying = false;
            if (current != null) {
                current.setPlaying(false);
                updateCurrentInformationAsync(current);
            }
            view.showPausedState();
            return;
        }
        if (player != null && player.isPlaying()) {
            timePause = player.getCurrentPosition();
            player.pause();
        }
        isRunnable = false;
        isPlaying = false;
        if (current != null) {
            current.setPlaying(false);
            updateCurrentInformationAsync(current);
        }
        view.showPausedState();
    }

    // ========================================================================
    // endOfAudio コールバック
    // ========================================================================

    public void endOfAudio() {
        if (isFormat202) {
            nextSection();
        } else {
            playFileSegmentForDaisy30();
        }
    }

    // ========================================================================
    // TTS読み上げ制御（オーディオなし書籍用）
    // ========================================================================

    private boolean isReadAloudMode = false;

    /**
     * オーディオがないセクションのTTS読み上げを開始する。
     * セクションロード後に呼ばれる。
     */
    public void startReadAloud() {
        if (listStringText == null || listStringText.isEmpty()) {
            return;
        }
        isReadAloudMode = true;
        view.applyReadAloudSettings();
        positionSentence = 0;
        speakCurrentSentence();
    }

    /**
     * TTS読み上げを停止する。
     */
    public void stopReadAloud() {
        isReadAloudMode = false;
        view.stopReadAloud();
    }

    /**
     * 現在のセンテンスを読み上げる。
     * 旧かなづかいの書籍では、画面表示用の原文ではなくTTS用に変換した文を渡す。
     */
    private void speakCurrentSentence() {
        if (!isReadAloudMode) return;
        if (positionSentence >= listStringText.size()) return;
        view.highlightSentence(positionSentence);
        String ttsText = listStringText.get(positionSentence);
        if (listTtsText != null && positionSentence < listTtsText.size()) {
            ttsText = listTtsText.get(positionSentence);
        }
        view.speakSentence(ttsText, positionSentence);
    }

    // ========================================================================
    // 旧かなづかい→現代かなづかい変換（TTS読み上げ用）
    // ========================================================================

    /**
     * 書籍の先頭から最大2000文字を集めて旧かなづかいの判定を行う。
     * 判定結果はこのPresenter（読書セッション）の間保持する。
     */
    private void prepareKyukanaFromBook() {
        if (kyukanaTts == null || !kyukanaTts.isEnabled() || kyukanaTts.isPrepared()) {
            return;
        }
        if (book == null) {
            return;
        }
        StringBuilder sample = new StringBuilder();
        List<? extends Navigable> sections = book.getChildren();
        if (sections != null) {
            for (Navigable child : sections) {
                if (sample.length() >= KyukanaTtsHelper.SAMPLE_LENGTH) {
                    break;
                }
                if (!(child instanceof Section)) {
                    continue;
                }
                try {
                    Part[] parts = baseMode.getPartsFromSection((Section) child, path, isFormat202);
                    appendPartsToSample(sample, parts);
                } catch (Exception e) {
                    android.util.Log.w("KyukanaTts", "failed to load section for kana sample", e);
                }
            }
        }
        if (sample.length() > 0) {
            appendSampleText(kyukanaSample, sample.toString());
            if (kyukanaSample.length() >= KyukanaTtsHelper.MIN_SAMPLE_LENGTH) {
                kyukanaTts.prepareFromSample(kyukanaSample);
            }
        }
    }

    private void appendPartsToSample(StringBuilder sample, Part[] parts) {
        if (parts == null) {
            return;
        }
        for (Part part : parts) {
            if (sample.length() >= KyukanaTtsHelper.SAMPLE_LENGTH) {
                return;
            }
            if (part == null || part.getSnippets() == null) {
                continue;
            }
            for (Snippet snippet : part.getSnippets()) {
                if (sample.length() >= KyukanaTtsHelper.SAMPLE_LENGTH) {
                    return;
                }
                if (snippet != null) {
                    appendSampleText(sample, snippet.getText());
                }
            }
        }
    }

    /**
     * 現在のセクションの本文をTTS用に変換する。
     * まだ判定できていない場合は、現在の本文をサンプルに追加して判定を試みる。
     */
    private void prepareKyukanaForCurrentSection() {
        if (kyukanaTts == null || !kyukanaTts.isEnabled()) {
            listTtsText = listStringText;
            return;
        }
        if (!kyukanaTts.isPrepared()) {
            for (String text : listStringText) {
                appendSampleText(kyukanaSample, text);
                if (kyukanaSample.length() >= KyukanaTtsHelper.SAMPLE_LENGTH) {
                    break;
                }
            }
            if (kyukanaSample.length() >= KyukanaTtsHelper.MIN_SAMPLE_LENGTH) {
                kyukanaTts.prepareFromSample(kyukanaSample);
            }
        }
        listTtsText = kyukanaTts.convertAllForTts(listStringText);
    }

    private static void appendSampleText(StringBuilder sample, String text) {
        if (text == null || sample.length() >= KyukanaTtsHelper.SAMPLE_LENGTH) {
            return;
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.isEmpty()) {
            return;
        }
        if (sample.length() > 0) {
            sample.append(' ');
        }
        int remaining = KyukanaTtsHelper.SAMPLE_LENGTH - sample.length();
        if (remaining <= 0) {
            return;
        }
        if (normalized.length() > remaining) {
            sample.append(normalized, 0, remaining);
        } else {
            sample.append(normalized);
        }
    }

    /**
     * TTS読み上げ完了コールバック。Viewから呼ばれる。
     * 次のセンテンスに進むか、セクション末尾なら次のセクションに移動する。
     */
    public void onUtteranceCompleted(int sentenceIndex) {
        if (!isReadAloudMode) return;
        if (sentenceIndex < listStringText.size() - 1) {
            positionSentence = sentenceIndex + 1;
            speakCurrentSentence();
        } else {
            // セクション末尾 → 次のセクションへ
            nextSection();
        }
    }

    /**
     * 現在のセクションがオーディオなし（TTS読み上げモード）かどうか。
     */
    public boolean isReadAloudMode() {
        return isReadAloudMode;
    }

    // ========================================================================
    // NavigationListener.onNext 共通部分
    // ========================================================================

    public void onNavigationNext(Section section) {
        try {
            Part[] parts;
            if (isFormat202) {
                parts = baseMode.getPartsFromSection(section, path, isFormat202);
            } else {
                parts = baseMode.getPartsFromSectionDaisy30(section, path, isFormat202,
                        listId, positionSection, baseMode.getBookContext(path));
            }
            loadSnippetsAndAudio(parts);
            view.onSectionLoaded();
        } catch (Exception e) {
            if (!view.isActivityFinishing()) {
                view.showErrorDialog(e);
            }
        }
    }

    /**
     * スキッパブル構造（ページ番号など）を読み飛ばす設定が有効な場合、
     * 対象の Part を除外した配列を返す。
     */
    private Part[] filterSkippableParts(Part[] parts) {
        if (!SkippableConfig.isSkipEnabled()) {
            return parts;
        }
        List<Part> filtered = new ArrayList<>();
        for (Part part : parts) {
            if (SkippableConfig.isPageNumberCustomTest(part.getCustomTest())
                    || SkippableConfig.isSkippableEpubType(part.getEpubType())) {
                continue;
            }
            filtered.add(part);
        }
        return filtered.toArray(new Part[0]);
    }

    /** 音声付きセクションで1つのスニペットが長い場合、文単位に分割してハイライトする閾値。 */
    private static final int AUDIO_HIGHLIGHT_SPLIT_THRESHOLD = 100;
    private static final int AUDIO_HIGHLIGHT_MAX_CHUNK_CHARS = 160;

    private void loadSnippetsAndAudio(Part[] parts) {
        parts = filterSkippableParts(parts);
        listStringText = new ArrayList<>();
        listTimeBegin = new ArrayList<>();
        listTimeEnd = new ArrayList<>();
        hashMapBegin = new LinkedHashMap<>();
        hashMapEnd = new LinkedHashMap<>();
        List<Integer> listClipBegin = new ArrayList<>();
        List<Integer> listClipEnd = new ArrayList<>();
        String fileName = null;
        StringBuilder content = new StringBuilder();
        String imageSrc = null;
        Snippet previousSnippet = null;
        String previousText = "";

        for (Part part : parts) {
            // テキスト・画像の抽出
            int sizeOfPart = part.getSnippets().size();
            boolean partHasAudio = !part.getAudioElements().isEmpty();
            List<Integer> partUnitCharCounts = new ArrayList<>();
            for (int i = 0; i < sizeOfPart; i++) {
                Snippet snippet = part.getSnippets().get(i);
                String text = snippet.getText();
                if (partHasAudio) {
                    // 旧形式の1スニペット＝長文の場合は、文単位に分割して
                    // 文字数比で音声のハイライト区間を割り当てる。
                    List<String> units = splitAudioHighlightText(text);
                    for (String unit : units) {
                        listStringText.add(unit);
                        partUnitCharCounts.add(Math.max(1, unit.length()));
                    }
                } else {
                    // audioなし（TTS）: 長い文のみ句読点で分割
                    if (text.length() >= 100) {
                        Collections.addAll(listStringText, text.split("[、。,\\.\\n\u3000]+", -1));
                    } else {
                        listStringText.add(text);
                    }
                }
                // 元HTMLで同じ段落内のspanが句読点ごとに分かれている場合、
                // スニペットごとに改行を入れると不自然な改行になる。
                // 段落などのブロック境界でのみ改行し、同じブロック内は連結する。
                // 段落先頭の全角空白や空段落はSnippet側でprefixとして復元する。
                String prefix = snippet.getDisplayPrefix(previousSnippet);
                if (prefix == null) {
                    // 既存のSnippet実装・モックとの互換性のため既定の改行規則に戻す。
                    prefix = (previousSnippet == null) ? "" : "\n";
                }
                content.append(prefix);
                if (previousSnippet != null && prefix.isEmpty()
                        && snippet.continuesLineFrom(previousSnippet)
                        && needsSpaceBetween(previousText, text)) {
                    content.append(' ');
                }
                content.append(text);
                previousSnippet = snippet;
                previousText = text;
                if (snippet instanceof DaisySnippet) {
                    String img = ((DaisySnippet) snippet).getImg();
                    if (img != null && !img.isEmpty()) {
                        imageSrc = img;
                    }
                }
            }

            // オーディオタイミングの抽出
            List<Audio> audioElements = part.getAudioElements();
            int audioElementsSize = audioElements.size();
            if (audioElementsSize > 0) {
                Audio audio = audioElements.get(0);
                int clipBegin = audio.getClipBegin();
                int clipEnd = audioElements.get(audioElementsSize - 1).getClipEnd();
                if (fileName == null || !fileName.equals(audio.getAudioFilename())) {
                    if (fileName != null) {
                        hashMapBegin.put(fileName, listClipBegin);
                        hashMapEnd.put(fileName, listClipEnd);
                        listClipBegin = new ArrayList<>();
                        listClipEnd = new ArrayList<>();
                    }
                    fileName = audio.getAudioFilename();
                }
                if (partUnitCharCounts.size() <= 1) {
                    listTimeBegin.add(clipBegin);
                    listTimeEnd.add(clipEnd);
                    listClipBegin.add(clipBegin);
                    listClipEnd.add(clipEnd);
                } else {
                    int totalChars = 0;
                    for (int charCount : partUnitCharCounts) {
                        totalChars += charCount;
                    }
                    int duration = Math.max(0, clipEnd - clipBegin);
                    int cursor = clipBegin;
                    int cumulative = 0;
                    for (int i = 0; i < partUnitCharCounts.size(); i++) {
                        cumulative += partUnitCharCounts.get(i);
                        int unitEnd = (i == partUnitCharCounts.size() - 1)
                                ? clipEnd
                                : clipBegin + (int) Math.round(
                                (double) duration * (double) cumulative / (double) totalChars);
                        if (unitEnd < cursor) {
                            unitEnd = cursor;
                        }
                        listTimeBegin.add(cursor);
                        listTimeEnd.add(unitEnd);
                        listClipBegin.add(cursor);
                        listClipEnd.add(unitEnd);
                        cursor = unitEnd;
                    }
                }
            }
        }
        if (fileName != null) {
            hashMapBegin.put(fileName, listClipBegin);
            hashMapEnd.put(fileName, listClipEnd);
        }

        // TTS読み上げ用の文を準備（表示用の listStringText は原文のまま）
        prepareKyukanaForCurrentSection();

        // DAISY30: オーディオリスト構築
        if (!isFormat202) {
            String audioFileName = "";
            listAudio = new ArrayList<>();
            countAudio = 0;
            for (Part part : parts) {
                if (part.getAudioElements().size() > 0) {
                    Audio audioSegment = part.getAudioElements().get(0);
                    if (!audioSegment.getAudioFilename().equals(audioFileName)) {
                        listAudio.add(audioSegment);
                        audioFileName = audioSegment.getAudioFilename();
                    }
                }
            }
        }

        // View にコンテンツ通知（大量テキストによるUI遅延を防止するため上限を設ける）
        final String displayText = content.length() > 4000
                ? content.substring(0, 4000) + "…"
                : content.toString();
        final String displayImage = imageSrc;
        view.displayContent(displayText);
        if (displayImage != null) {
            view.displayImage(displayImage);
        }

        // オーディオ再生
        if (isFormat202) {
            try {
                for (Part part : parts) {
                    for (Audio audioSegment : part.getAudioElements()) {
                        audioPlayer.playFileSegment(audioSegment);
                    }
                }
            } catch (Exception e) {
                // audio not found
            }
        } else {
            if (listAudio.size() > 0) {
                audioPlayer.playFileSegment(listAudio.get(0));
            }
        }

        // seek to time (モード切替時)
        if (listTimeEnd.size() > 0 && isFormat202 && time != -1) {
            player.seekTo(time);
            time = -1;
        }
    }

    /**
     * 音声付きの長いスニペットを、文末記号や長さでハイライト用の断片に分割する。
     * 表示テキスト自体は変更しないため、各断片は元テキストの連続部分文字列になる。
     */
    private static List<String> splitAudioHighlightText(String text) {
        if (text == null) {
            return Collections.singletonList("");
        }
        if (text.length() < AUDIO_HIGHLIGHT_SPLIT_THRESHOLD) {
            return Collections.singletonList(text);
        }
        List<String> chunks = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?') {
                addAudioChunk(chunks, text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            addAudioChunk(chunks, text.substring(start));
        }
        if (chunks.size() <= 1) {
            return Collections.singletonList(text);
        }
        return chunks;
    }

    private static void addAudioChunk(List<String> chunks, String raw) {
        String chunk = raw.trim();
        if (chunk.isEmpty()) {
            return;
        }
        int index = 0;
        while (index < chunk.length()) {
            int end = Math.min(chunk.length(),
                    index + AUDIO_HIGHLIGHT_MAX_CHUNK_CHARS);
            if (end < chunk.length()) {
                int comma = Math.max(chunk.lastIndexOf('、', end - 1),
                        chunk.lastIndexOf('，', end - 1));
                if (comma > index + 20) {
                    end = comma + 1;
                }
            }
            String part = chunk.substring(index, end).trim();
            if (!part.isEmpty()) {
                chunks.add(part);
            }
            index = end;
        }
    }

    /**
     * 同じ段落内のインラインspanを連結する際、英語などの単語間に必要な
     * 半角スペースを補う。日本語の句読点後にはスペースを入れない。
     */
    private static boolean needsSpaceBetween(String previous, String next) {
        if (previous == null || previous.isEmpty() || next == null || next.isEmpty()) {
            return false;
        }
        char p = previous.charAt(previous.length() - 1);
        char n = next.charAt(0);
        boolean previousAscii = p > 0x20 && p < 0x7F
                && p != '(' && p != '[' && p != '{' && p != '\'' && p != '"' && p != '-';
        boolean nextAsciiWord = (n >= '0' && n <= '9')
                || (n >= 'A' && n <= 'Z')
                || (n >= 'a' && n <= 'z');
        return previousAscii && nextAsciiWord;
    }

    // ========================================================================
    // 現在情報の保存
    // ========================================================================

    public void handleCurrentInformation() {
        String audioName = "";
        if (!isFormat202 && listAudio != null && !listAudio.isEmpty()) {
            audioName = listAudio.get(countAudio).getAudioFilename();
        }
        int currentPosition = (player != null) ? player.getCurrentPosition() : 0;
        String activity = view.getActivityName();
        CurrentInformation currentInformation;
        if (current == null) {
            currentInformation = baseMode.createCurrentInformation(audioName, activity,
                    positionSection, currentPosition, isPlaying);
            sql.addCurrentInformation(currentInformation);
        } else {
            currentInformation = baseMode.updateCurrentInformation(current, audioName, activity,
                    positionSection, positionSentence, currentPosition, isPlaying);
            sql.updateCurrentInformation(currentInformation);
        }
    }

    // ========================================================================
    // AudioCallbackListener
    // ========================================================================

    private final org.androiddaisyreader.AudioCallbackListener audioCallbackListener =
            new org.androiddaisyreader.AudioCallbackListener() {
                @Override
                public void endOfAudio() {
                    ReaderPresenter.this.endOfAudio();
                }
            };

    // ========================================================================
    // ユーティリティ
    // ========================================================================

    private String[] splitHref(String href) {
        return href.split("#");
    }

    private int parseSectionSafely(String section) {
        if (section == null || section.trim().isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(section.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public void refreshNavigator() {
        if (book != null) {
            navigatorOfTableContents = new Navigator(book);
        }
    }

    public void destroy() {
        if (player != null) {
            try {
                if (player.isPlaying()) {
                    player.stop();
                }
                player.release();
                player = null;
            } catch (Exception e) {
                // ignore
            }
        }
    }
}
