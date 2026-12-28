package org.areseducation.sync;

import android.content.Context;
import android.net.Network;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AresServerClient {
    private static final String ENDPOINT =
            BuildConfig.LOCAL_SERVER_URL + "/tracker/prepare_due_usage_upload.php";
    private static final String SCHEDULE_ENDPOINT =
            BuildConfig.LOCAL_SERVER_URL + "/tracker/collection_schedule.json";
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    public interface Callback {
        void onSuccess(boolean downloaded);
        void onError(String message);
    }

    private AresServerClient() {
    }

    public static void testAndDownload(
            Context context,
            Network network,
            Callback callback) {
        EXECUTOR.execute(() -> {
            try {
                callback.onSuccess(downloadBlocking(context, network, null));
            } catch (Exception ex) {
                callback.onError(ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }
        });
    }

    public static synchronized void refreshScheduleBlocking(Context context, Network network)
            throws IOException {
        if (network == null) {
            throw new IOException("No ARES local network is available.");
        }

        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) network.openConnection(new URL(SCHEDULE_ENDPOINT));
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("ARES schedule request returned HTTP " + status + ".");
            }
            if (connection.getContentLengthLong() > CollectionScheduleJson.MAX_BYTES) {
                return;
            }
            try (InputStream input = connection.getInputStream()) {
                CollectionSchedule.acceptServerSchedule(context, CollectionScheduleJson.read(input));
            } catch (IOException ignored) {
                // Reachability is established. An unusable body leaves the calendar in place.
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    public static synchronized boolean downloadBlocking(
            Context context,
            Network network,
            String expectedCollectionId) throws IOException {
        if (network == null) {
            throw new IOException("No Wi-Fi network is available.");
        }

        try {
            refreshScheduleBlocking(context, network);
        } catch (IOException ignored) {
            // Usage collection can still proceed with the locally available calendar.
        }

        CollectionSchedule schedule = CollectionSchedule.load(context);
        int cursor = schedule.cursor(context);
        CollectionSchedule.Collection due = schedule.dueAfter(cursor, schedule.today());
        if (!EnrollmentStore.isEnrolled(context) || due == null
                || (expectedCollectionId != null && !expectedCollectionId.equals(due.id))) {
            return false;
        }

        HttpURLConnection connection = null;
        File partial = null;
        try {
            String endpoint = ENDPOINT;
            if (cursor >= 0) {
                endpoint += "?last_completed=" + schedule.collections.get(cursor).id;
            }

            URL url = new URL(endpoint);
            connection = (HttpURLConnection) network.openConnection(url);
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "text/csv");

            int status = connection.getResponseCode();
            String collection = connection.getHeaderField("X-ARES-Collection");

            if (status == HttpURLConnection.HTTP_NO_CONTENT
                    || (status == HttpURLConnection.HTTP_BAD_REQUEST && cursor >= 0)) {
                return false;
            }

            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("ARES server returned HTTP " + status + ".");
            }

            if (!due.id.equals(collection)) {
                // A server on a different schedule may have offered an older report.
                return false;
            }

            String fileName = fileNameFromDisposition(
                    connection.getHeaderField("Content-Disposition"));
            if (fileName == null || fileName.isEmpty()) {
                throw new IOException("ARES server response did not include a usage filename.");
            }

            File pendingDir = new File(context.getFilesDir(), "pending");
            if (!pendingDir.exists() && !pendingDir.mkdirs()) {
                throw new IOException("Could not create app-private pending directory.");
            }

            String safeName = safeFileName(fileName);
            if (safeName.equals(".") || safeName.equals("..") || safeName.endsWith(".part")) {
                throw new IOException("ARES server returned an invalid usage filename.");
            }
            File target = new File(pendingDir, safeName);
            partial = new File(pendingDir, target.getName() + ".part");
            if (partial.exists() && !partial.delete()) {
                throw new IOException("Could not replace a stale partial download.");
            }

            long bytes = 0;
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(partial)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    bytes += read;
                }
            }

            if (bytes <= 0) {
                throw new IOException("ARES server returned an empty usage file.");
            }
            if (!partial.renameTo(target)) {
                throw new IOException("Could not finalize the pending usage file.");
            }
            partial = null;

            CollectionSchedule.markCompleted(context, collection);
            CentralUploadScheduler.enqueuePending(context);
            CollectionReminderScheduler.scheduleAll(context);
            return true;
        } finally {
            if (partial != null && partial.exists()) {
                partial.delete();
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String fileNameFromDisposition(String disposition) {
        if (disposition == null) {
            return null;
        }
        for (String part : disposition.split(";")) {
            String trimmed = part.trim();
            if (trimmed.toLowerCase(Locale.US).startsWith("filename=")) {
                String value = trimmed.substring("filename=".length()).trim();
                if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
                    value = value.substring(1, value.length() - 1);
                }
                return value;
            }
        }
        return null;
    }

    private static String safeFileName(String fileName) {
        return fileName.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
