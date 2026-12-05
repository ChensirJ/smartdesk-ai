package com.smartdesk.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdesk.ai.entity.DocumentChunk;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface DocumentChunkMapper extends BaseMapper<DocumentChunk> {

    /**
     * MySQL ngram 全文检索，与 Qdrant 向量检索组成混合检索（Hybrid Search）
     */
    @Select("SELECT * FROM document_chunk WHERE MATCH(content) AGAINST(#{query} IN NATURAL LANGUAGE MODE) LIMIT #{limit}")
    List<DocumentChunk> fullTextSearch(@Param("query") String query, @Param("limit") int limit);
}
