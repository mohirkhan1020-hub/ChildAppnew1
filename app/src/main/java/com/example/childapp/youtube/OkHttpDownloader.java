package com.example.childapp.youtube;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;

public class OkHttpDownloader extends Downloader {

    private static volatile OkHttpDownloader instance;
    private final OkHttpClient client;

    private OkHttpDownloader() {
        this.client = new OkHttpClient.Builder()
                .retryOnConnectionFailure(true)
                .readTimeout(30, TimeUnit.SECONDS)
                .connectTimeout(15, TimeUnit.SECONDS)
                .build();
    }

    public static OkHttpDownloader getInstance() {
        if (instance == null) {
            synchronized (OkHttpDownloader.class) {
                if (instance == null) {
                    instance = new OkHttpDownloader();
                }
            }
        }
        return instance;
    }

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        byte[] rawData = request.dataToSend();
        RequestBody body = null;
        if (rawData != null) {
            body = RequestBody.create(null, rawData);
        } else if ("POST".equalsIgnoreCase(request.httpMethod())) {
            body = RequestBody.create(null, new byte[0]);
        }

        okhttp3.Request.Builder builder = new okhttp3.Request.Builder()
                .method(request.httpMethod(), body)
                .url(request.url());

        for (Map.Entry<String, List<String>> header : request.headers().entrySet()) {
            builder.removeHeader(header.getKey());
            for (String val : header.getValue()) {
                builder.addHeader(header.getKey(), val);
            }
        }

        if (request.headers().get("User-Agent") == null || request.headers().get("User-Agent").isEmpty()) {
            builder.header("User-Agent", YouTubeBackend.USER_AGENT);
        }

        okhttp3.Response okResponse = client.newCall(builder.build()).execute();
        if (okResponse.code() == 429) {
            okResponse.close();
            throw new ReCaptchaException("reCaptcha challenge requested", request.url());
        }

        ResponseBody responseBody = okResponse.body();
        String responseBodyString = responseBody != null ? responseBody.string() : "";
        String latestUrl = okResponse.request().url().toString();

        return new Response(
                okResponse.code(),
                okResponse.message(),
                okResponse.headers().toMultimap(),
                responseBodyString,
                latestUrl
        );
    }
}
