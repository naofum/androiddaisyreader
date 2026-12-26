package org.androiddaisyreader.worker;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.androiddaisyreader.machiiroconvert.MachiiroClient;
import org.androiddaisyreader.machiiroconvert.MunicipalityNameMatcher;
import org.androiddaisyreader.machiiroconvert.model.Municipality;
import org.androiddaisyreader.mykohoconvert.MyKohoClient;
import org.androiddaisyreader.mykohoconvert.MyKohoInfo;
import org.androiddaisyreader.model.DaisyBookInfo;
import org.androiddaisyreader.sqlite.SQLiteDaisyBookHelper;
import org.androiddaisyreader.utils.Constants;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 広報紙の図書一覧をバックグラウンドで同期する Worker。
 * MainActivity 起動時に OneTimeWorkRequest で実行される。
 *
 * <p>マチイロの一覧を先に取得し、その名称と一致しないマイ広報紙の自治体を
 * 追加登録する。取得に失敗した場合は前回の一覧を壊さないよう、
 * 全ソースを取得・統合できてから1トランザクションで置き換える。</p>
 */
public class KohoSyncWorker extends Worker {

    private static final String TAG = "KohoSyncWorker";

    public KohoSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();

        // 1. Machiiro (先に取得)
        List<Municipality> municipalities;
        try (MachiiroClient client = new MachiiroClient()) {
            municipalities = client.getMunicipalities();
        } catch (Exception e) {
            Log.e(TAG, "Machiiro sync failed", e);
            return retryOrGiveUp();
        }

        List<DaisyBookInfo> combined = new ArrayList<>();
        Set<String> seenPaths = new HashSet<>();
        int sort = 1;
        for (Municipality municipality : municipalities) {
            DaisyBookInfo info = new DaisyBookInfo(
                    String.valueOf(municipality.getId()),
                    municipality.getName(),
                    "machiiro://" + municipality.getId(),
                    municipality.getName(),
                    Constants.MACHIIRO_SITE_NAME,
                    "",
                    0
            );
            addUnique(combined, seenPaths, info);
        }
        Set<String> machiiroKeys = MunicipalityNameMatcher.buildMachiiroKeys(municipalities);

        // 2. municipalities.xml（旧来の補助ソース・フォールバック用）
        List<MyKohoInfo> xmlEntries = new ArrayList<>();
        try (InputStream xmlStream = context.getAssets().open("municipalities.xml")) {
            xmlEntries.addAll(MyKohoClient.parseMunicipalitiesXml(xmlStream));
        } catch (Exception e) {
            Log.w(TAG, "municipalities.xml の読み込みに失敗しました", e);
        }

        // 3. マイ広報紙一覧
        boolean myKohoFailed = false;
        List<MyKohoInfo> onlineEntries = null;
        try (MyKohoClient myKohoClient = new MyKohoClient()) {
            onlineEntries = myKohoClient.fetchMunicipalities();
        } catch (Exception e) {
            Log.e(TAG, "MyKoho sync failed", e);
            myKohoFailed = true;
        }

        int myKohoAdded = 0;
        if (onlineEntries != null) {
            for (MyKohoInfo info : onlineEntries) {
                if (MunicipalityNameMatcher.isInMachiiro(
                        info.getPrefecture(), info.getMunicipality(), machiiroKeys)) {
                    continue;
                }
                String displayName = MunicipalityNameMatcher.toDisplayName(
                        info.getPrefecture(), info.getMunicipality());
                String internalUri = MunicipalityNameMatcher.toMyKohoUri(
                        info.getLgCode(), info.getMyKohoCode());
                if (internalUri.isEmpty()) {
                    continue;
                }
                DaisyBookInfo bookInfo = new DaisyBookInfo(
                        info.getLgCode(),
                        displayName,
                        internalUri,
                        displayName,
                        Constants.MYKOHO_SITE_NAME,
                        "",
                        0
                );
                if (addUnique(combined, seenPaths, bookInfo)) {
                    myKohoAdded++;
                }
            }
        } else {
            // オンライン一覧が取得できない場合はXMLのmykoho://をフォールバックとして使う
            for (MyKohoInfo info : xmlEntries) {
                if (!info.getLgUrl().startsWith("mykoho://")) {
                    continue;
                }
                if (MunicipalityNameMatcher.isFullNameInMachiiro(
                        info.getMunicipality(), machiiroKeys)) {
                    continue;
                }
                DaisyBookInfo bookInfo = new DaisyBookInfo(
                        info.getLgCode(),
                        info.getMunicipality(),
                        info.getLgUrl(),
                        info.getMunicipality(),
                        Constants.MYKOHO_SITE_NAME,
                        "",
                        0
                );
                if (addUnique(combined, seenPaths, bookInfo)) {
                    myKohoAdded++;
                }
            }
        }

        // 4. voicepage:// や https:// の既存XMLエントリは常に維持する
        int legacyAdded = 0;
        for (MyKohoInfo info : xmlEntries) {
            if (info.getLgUrl().startsWith("mykoho://")) {
                continue;
            }
            String publisher = Constants.KOHO_SITE_NAME;
            DaisyBookInfo bookInfo = new DaisyBookInfo(
                    info.getLgCode(),
                    info.getMunicipality(),
                    info.getLgUrl(),
                    info.getMunicipality(),
                    publisher,
                    "",
                    0
            );
            if (addUnique(combined, seenPaths, bookInfo)) {
                legacyAdded++;
            }
        }

        for (DaisyBookInfo info : combined) {
            info.setSort(sort++);
        }

        // 5. 全ソースを統合してから1回で置換する
        SQLiteDaisyBookHelper sqlHelper = SQLiteDaisyBookHelper.getInstance(context);
        sqlHelper.replaceAllDaisyBooks(combined, Constants.TYPE_KOHO_BOOK);

        Log.i(TAG, "Koho sync completed: total=" + combined.size()
                + ", machiiro=" + municipalities.size()
                + ", mykoho=" + myKohoAdded
                + ", legacy=" + legacyAdded);

        if (myKohoFailed) {
            return retryOrGiveUp();
        }
        return Result.success();
    }

    private Result retryOrGiveUp() {
        if (getRunAttemptCount() >= 2) {
            Log.w(TAG, "Max retry attempts reached, giving up");
            return Result.failure();
        }
        return Result.retry();
    }

    private static boolean addUnique(List<DaisyBookInfo> list, Set<String> seenPaths,
                                     DaisyBookInfo info) {
        if (info == null || info.getPath() == null || info.getPath().isEmpty()) {
            return false;
        }
        if (!seenPaths.add(info.getPath())) {
            return false;
        }
        list.add(info);
        return true;
    }
}
