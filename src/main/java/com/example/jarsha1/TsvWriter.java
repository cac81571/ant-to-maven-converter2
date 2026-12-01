package com.example.jarsha1;

import com.example.jarsha1.model.LookupResult;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class TsvWriter implements AutoCloseable {
    private final Writer writer;
    private final boolean closeOnFinish;

    public TsvWriter(Path outputFile) throws IOException {
        if (outputFile == null) {
            this.writer = new BufferedWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8));
            this.closeOnFinish = false;
        } else {
            if (outputFile.getParent() != null) {
                Files.createDirectories(outputFile.getParent());
            }
            this.writer = Files.newBufferedWriter(outputFile, StandardCharsets.UTF_8);
            this.closeOnFinish = true;
        }
    }

    public void writeHeader() throws IOException {
        writer.write(TsvFormat.HEADER);
        writer.write('\n');
    }

    public void writeRow(LookupResult result) throws IOException {
        writer.write(escape(nullToEmpty(result.getJarName())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getJarDirPath())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getSha1())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getSha1Hit())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getGroupId())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getArtifactId())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getVersion())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getReleaseDate())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getMajorLatestVersion())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getMajorLatestReleaseDate())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getAllLatestVersion())));
        writer.write('\t');
        writer.write(escape(nullToEmpty(result.getAllLatestReleaseDate())));
        writer.write('\t');
        writer.write(result.getStatus().name());
        writer.write('\n');
    }

    public void writeAll(List<LookupResult> results) throws IOException {
        writeHeader();
        for (LookupResult result : results) {
            writeRow(result);
        }
        writer.flush();
    }

    @Override
    public void close() throws IOException {
        writer.flush();
        if (closeOnFinish) {
            writer.close();
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String escape(String value) {
        if (value.indexOf('\t') < 0 && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return value.replace("\t", " ").replace("\r", " ").replace("\n", " ");
    }
}
