package app.lad.android;

import android.net.Uri;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.common.api.Scope;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

final class GoogleApi {
    static final String TASKS = "https://www.googleapis.com/auth/tasks";
    static final String DRIVE = "https://www.googleapis.com/auth/drive.appdata";
    static final String CALENDAR = "https://www.googleapis.com/auth/calendar";
    private static final String TASK_BASE = "https://tasks.googleapis.com/tasks/v1";
    private static final String DRIVE_BASE = "https://www.googleapis.com/drive/v3";
    private static final String CALENDAR_BASE = "https://www.googleapis.com/calendar/v3";
    private static final String UPLOAD = "https://www.googleapis.com/upload/drive/v3";
    private final String token;

    GoogleApi(String token) {
        if (token == null || token.trim().isEmpty()) throw new IllegalArgumentException("Потрібен доступ до Google.");
        this.token = token;
    }

    static AuthorizationRequest request(String scope) {
        return AuthorizationRequest.builder()
            .setRequestedScopes(scope.equals(TASKS) || scope.equals(CALENDAR)
                ? java.util.List.of(new Scope(TASKS), new Scope(CALENDAR))
                : Collections.singletonList(new Scope(scope))).build();
    }

    JSONArray taskLists() throws Exception {
        return pages(TASK_BASE + "/users/@me/lists?maxResults=100", "items");
    }

    void saveTaskList(String id, String title) throws Exception {
        JSONObject body = new JSONObject().put("title", title);
        String path = TASK_BASE + "/users/@me/lists";
        json(id.isEmpty() ? "POST" : "PATCH", id.isEmpty() ? path : path + "/" + Uri.encode(id), body);
    }

    void deleteTaskList(String id) throws Exception {
        send("DELETE", TASK_BASE + "/users/@me/lists/" + Uri.encode(id), null, "application/json");
    }

    JSONArray tasks(String list) throws Exception {
        return pages(taskPath(list) + "?maxResults=100&showCompleted=true&showHidden=true", "items");
    }

    JSONObject createTask(String list, JSONObject body) throws Exception {
        return json("POST", taskPath(list), body);
    }

    void updateTask(String list, String id, JSONObject body) throws Exception {
        json("PATCH", taskPath(list) + "/" + Uri.encode(id), body);
    }

    void deleteTask(String list, String id) throws Exception {
        send("DELETE", taskPath(list) + "/" + Uri.encode(id), null, null);
    }

    private String taskPath(String list) {
        return TASK_BASE + "/lists/" + Uri.encode(list) + "/tasks";
    }

    JSONArray calendars() throws Exception {
        return pages(CALENDAR_BASE + "/users/me/calendarList?maxResults=100", "items");
    }

    JSONArray calendarEvents(String calendarId, String timeMin, String timeMax) throws Exception {
        String path = CALENDAR_BASE + "/calendars/" + Uri.encode(calendarId)
            + "/events?singleEvents=true&orderBy=startTime&maxResults=250"
            + "&timeMin=" + Uri.encode(timeMin)
            + "&timeMax=" + Uri.encode(timeMax);
        return pages(path, "items");
    }

    JSONObject createCalendarEvent(String calendarId, JSONObject body) throws Exception {
        return json("POST", CALENDAR_BASE + "/calendars/" + Uri.encode(calendarId) + "/events", body);
    }

    void deleteCalendarEvent(String calendarId, String eventId) throws Exception {
        send("DELETE", calendarEventPath(calendarId, eventId), null, null);
    }

    JSONObject calendarEvent(String calendarId, String eventId) throws Exception {
        return json("GET", calendarEventPath(calendarId, eventId), null);
    }

    JSONObject rescheduleCalendarEvent(String calendarId, String eventId, JSONObject body, String etag) throws Exception {
        return new JSONObject(send("PATCH", calendarEventPath(calendarId, eventId) + "?sendUpdates=all",
            body.toString(), "application/json", etag));
    }

    private static String calendarEventPath(String calendarId, String eventId) {
        return CALENDAR_BASE + "/calendars/" + Uri.encode(calendarId) + "/events/" + Uri.encode(eventId);
    }

    void saveBackup(String device, String snapshot) throws Exception {
        JSONArray files = backups("name = 'lad-" + device + ".json'");
        if (files.length() > 0) {
            String id = Uri.encode(files.getJSONObject(0).getString("id"));
            send("PATCH", UPLOAD + "/files/" + id + "?uploadType=media", snapshot, "application/json");
            return;
        }
        String boundary = "lad-" + java.util.UUID.randomUUID();
        JSONObject metadata = new JSONObject().put("name", "lad-" + device + ".json")
            .put("parents", new JSONArray().put("appDataFolder"))
            .put("appProperties", new JSONObject().put("kind", "lad-backup"));
        String body = "--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"
            + metadata + "\r\n--" + boundary + "\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"
            + snapshot + "\r\n--" + boundary + "--\r\n";
        send("POST", UPLOAD + "/files?uploadType=multipart", body, "multipart/related; boundary=" + boundary);
    }

    String latestBackup() throws Exception {
        JSONArray files = backups("appProperties has { key='kind' and value='lad-backup' }");
        if (files.length() == 0) return null;
        return send("GET", DRIVE_BASE + "/files/" + Uri.encode(files.getJSONObject(0).getString("id"))
            + "?alt=media", null, null);
    }

    String mediaId(String name) throws Exception {
        var matches = backups("name = 'journal-" + name + "'");
        return matches.length()==0 ? null : matches.getJSONObject(0).getString("id");
    }

    String uploadMedia(java.io.File file) throws Exception {
        String boundary="lad-"+java.util.UUID.randomUUID();
        String metadata=new JSONObject().put("name","journal-"+file.getName())
            .put("parents",new JSONArray().put("appDataFolder")).toString();
        byte[] prefix=("--"+boundary+"\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n"+metadata+
            "\r\n--"+boundary+"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] suffix=("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8);
        HttpURLConnection request=(HttpURLConnection)new URL(UPLOAD+"/files?uploadType=multipart&fields=id,sha256Checksum").openConnection();
        try {
            request.setRequestMethod("POST");
            request.setRequestProperty("Authorization","Bearer "+token);
            request.setRequestProperty("Content-Type","multipart/related; boundary="+boundary);
            request.setConnectTimeout(15000);request.setReadTimeout(90000);
            request.setDoOutput(true);
            request.setFixedLengthStreamingMode(prefix.length+file.length()+suffix.length);
            try(var out=request.getOutputStream();var in=new java.io.FileInputStream(file)) {
                out.write(prefix);JournalMedia.transfer(in,out);out.write(suffix);
            }
            if(request.getResponseCode()/100!=2) throw new HttpError(request.getResponseCode());
            try(var input=request.getInputStream()) {
                var bytes=new java.io.ByteArrayOutputStream();
                JournalMedia.transfer(input,bytes);
                JSONObject result=new JSONObject(bytes.toString("UTF-8"));
                if(result.has("sha256Checksum") && !file.getName().startsWith(result.getString("sha256Checksum")))
                    throw new IOException("Помилка перевірки вкладення");
                return result.getString("id");
            }
        } finally { request.disconnect(); }
    }

    void downloadMedia(android.content.Context app,String id,String name) throws Exception {
        var connection=(HttpURLConnection)new URL(DRIVE_BASE+"/files/"+Uri.encode(id)+"?alt=media").openConnection();
        try {
            connection.setRequestProperty("Authorization","Bearer "+token);
            connection.setConnectTimeout(15000);connection.setReadTimeout(90000);
            try(var in=connection.getInputStream()) {
                JournalMedia.storeFile(app,in,name.substring(65),name);
            }
        } finally {connection.disconnect();}
    }

    private JSONArray backups(String query) throws Exception {
        return pages(DRIVE_BASE + "/files?spaces=appDataFolder&orderBy=modifiedTime%20desc"
            + "&fields=nextPageToken,files(id,modifiedTime)&q=" + Uri.encode("trashed = false and " + query), "files");
    }

    private JSONArray pages(String address, String key) throws Exception {
        JSONArray all = new JSONArray();
        String next = "";
        do {
            JSONObject response = json("GET", address + (next.isEmpty() ? "" : "&pageToken=" + Uri.encode(next)), null);
            JSONArray items = response.optJSONArray(key);
            if (items != null) {
                for (int i = 0; i < items.length(); i++) all.put(items.getJSONObject(i));
            }
            next = response.optString("nextPageToken");
        } while (!next.isEmpty());
        return all;
    }

    private JSONObject json(String method, String address, JSONObject body) throws Exception {
        return new JSONObject(send(method, address, body == null ? null : body.toString(), "application/json"));
    }

    private String send(String method, String address, String body, String type) throws IOException {
        return send(method, address, body, type, null);
    }

    private String send(String method, String address, String body, String type, String etag) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(25_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            if (etag != null) connection.setRequestProperty("If-Match", etag);
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                connection.setRequestProperty("Content-Type", type);
                try (var stream = connection.getOutputStream()) {
                    stream.write(bytes);
                }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new HttpError(code);
            try (InputStream stream = connection.getInputStream()) {
                java.io.ByteArrayOutputStream result = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) result.write(buffer, 0, count);
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    static final class HttpError extends IOException {
        final int code;
        HttpError(int code) {
            super("Google повернув помилку HTTP " + code + ".");
            this.code = code;
        }
    }
}
