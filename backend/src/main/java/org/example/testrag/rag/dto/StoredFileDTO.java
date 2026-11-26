package org.example.testrag.rag.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class StoredFileDTO {
    /** 存储 URL（对象存储 key 或占位） */
    private String url;
    /** 检测出的文件类型（展示用，按扩展名得出） */
    private String detectedType;
    /** MIME 类型 */
    private String mimeType;
    private Long size;
    private String originalFilename;
}
