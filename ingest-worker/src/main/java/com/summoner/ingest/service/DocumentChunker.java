package com.summoner.ingest.service;

import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 文档分块器：滑动窗口切块（块长 ≤ chunkSize，重叠 overlap 保证边界语义连续）。
 *
 * <p>口径：bge-large-zh-v1.5 中文语义，块长 500 字符（约 250 token）+
 * 50 字符重叠——知识库 QA 场景小粒度块召回更准。</p>
 */
@Service
public class DocumentChunker {

    private static final int CHUNK_SIZE = 500;
    private static final int OVERLAP = 50;

    public List<String> chunk(String content) {
        List<String> chunks = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return chunks;
        }
        String text = content.strip();
        if (text.length() <= CHUNK_SIZE) {
            chunks.add(text);
            return chunks;
        }
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + CHUNK_SIZE, text.length());
            chunks.add(text.substring(start, end).strip());
            if (end == text.length()) {
                break;
            }
            start = end - OVERLAP;
        }
        return chunks;
    }
}
