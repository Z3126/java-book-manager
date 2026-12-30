package com.github.z3126.library.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 收紧 JSON 绑定规则：
 * <ul>
 *   <li>禁止把字符串/布尔/浮点数隐式转换成其他标量类型（例如 rating: 3.5、title: 123 一律 400）；</li>
 *   <li>拒绝尾随的多余 JSON 内容，避免一个请求体里悄悄忽略第二段数据。</li>
 * </ul>
 * 未知字段由 spring.jackson.deserialization.fail-on-unknown-properties=true 拒绝。
 */
@Configuration
public class JacksonConfig {

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer strictJsonCustomizer() {
        return builder -> builder.postConfigurer(mapper -> {
            mapper.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
            mapper.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
            mapper.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
            // 数字、浮点数、布尔值一律不得隐式转成字符串（例如 username: 123、excerpt: 12345 必须 400）。
            mapper.coercionConfigFor(LogicalType.Textual)
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        });
    }
}
