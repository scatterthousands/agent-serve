package com.smartshop.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/** 统一商品特征列表、幂等请求指纹和网关事件所用的 JSON 序列化。 */
@Component
public class JsonData {
    @Autowired
    private ObjectMapper mapper;

    public String encode(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Could not serialize business data", e);
        }
    }

    public List<String> strings(String value) {
        try {
            return mapper.readValue(value, new TypeReference<List<String>>() {});
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid string list in database", e);
        }
    }
}
