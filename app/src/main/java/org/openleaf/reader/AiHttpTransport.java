package org.openleaf.reader;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;

/** Internal transport; the caller validates the destination and owns cancellation. */
final class AiHttpTransport {
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final OkHttpClient client;

    // The deadline starts at execute(), not when the UI queues the work.
    AiHttpTransport(int timeoutMillis) {
        client = new OkHttpClient.Builder()
                .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .build();
    }

    Call newCall(String url, String key, String json) {
        okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(url);
        if (key != null && !key.trim().isEmpty()) {
            request.header("Authorization", "Bearer " + key.trim());
        }
        return client.newCall(request.post(RequestBody.create(json, JSON)).build());
    }

    String execute(Call call) throws IOException {
        try (Response response = call.execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null || body.contentLength() > MAX_RESPONSE_BYTES) return null;
            BufferedSource source = body.source();
            Buffer result = new Buffer();
            while (result.size() <= MAX_RESPONSE_BYTES) {
                long remaining = MAX_RESPONSE_BYTES + 1L - result.size();
                if (source.read(result, Math.min(8192L, remaining)) == -1) return result.readUtf8();
            }
            return null;
        }
    }
}
