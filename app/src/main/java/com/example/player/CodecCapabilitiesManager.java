package com.example.player;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.text.TextUtils;
import android.util.Log;

import androidx.media3.common.MimeTypes;

import java.util.ArrayList;
import java.util.List;

public class CodecCapabilitiesManager {

    private static final String TAG = "CodecCapabilities";

    public String buildCodecCapabilitiesReport() {
        MediaCodecInfo[] codecInfos = new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos();
        List<MediaCodecInfo> decoders = new ArrayList<>();
        List<MediaCodecInfo> encoders = new ArrayList<>();

        for (MediaCodecInfo codecInfo : codecInfos) {
            if (codecInfo.isEncoder()) {
                encoders.add(codecInfo);
            } else {
                decoders.add(codecInfo);
            }
        }

        StringBuilder report = new StringBuilder();
        report.append("Android ")
                .append(android.os.Build.VERSION.RELEASE)
                .append(" (API ")
                .append(android.os.Build.VERSION.SDK_INT)
                .append(")\n");
        report.append("Codec 总数: ").append(codecInfos.length).append('\n');
        report.append("Decoder: ").append(decoders.size()).append(" 个\n");
        report.append("Encoder: ").append(encoders.size()).append(" 个\n\n");

        appendCodecSection(report, "Decoders", decoders);
        report.append('\n');
        appendCodecSection(report, "Encoders", encoders);

        return report.toString().trim();
    }

    private void appendCodecSection(StringBuilder report, String title, List<MediaCodecInfo> codecInfos) {
        report.append("[").append(title).append("]\n");
        if (codecInfos.isEmpty()) {
            report.append("  none\n");
            return;
        }

        for (int index = 0; index < codecInfos.size(); index++) {
            MediaCodecInfo codecInfo = codecInfos.get(index);
            report.append(index + 1)
                    .append(". ")
                    .append(codecInfo.getName())
                    .append('\n');
            report.append("  kind: ")
                    .append(codecInfo.isEncoder() ? "encoder" : "decoder")
                    .append('\n');
            report.append("  impl: ").append(describeImplementation(codecInfo)).append('\n');

            String[] supportedTypes = codecInfo.getSupportedTypes();
            report.append("  mimeTypes: ").append(TextUtils.join(", ", supportedTypes)).append('\n');

            for (String mimeType : supportedTypes) {
                report.append("  - ").append(mimeType).append('\n');
            }

            if (index < codecInfos.size() - 1) {
                report.append('\n');
            }
        }
    }

    private String describeImplementation(MediaCodecInfo codecInfo) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            return "hardware/software detail unavailable before API 29";
        }

        List<String> tags = new ArrayList<>();
        if (codecInfo.isHardwareAccelerated()) {
            tags.add("hardware");
        }
        if (codecInfo.isSoftwareOnly()) {
            tags.add("software");
        }
        if (codecInfo.isVendor()) {
            tags.add("vendor");
        }
        if (codecInfo.isAlias()) {
            tags.add("alias");
        }
        if (tags.isEmpty()) {
            tags.add("unspecified");
        }
        return TextUtils.join(", ", tags);
    }
}
