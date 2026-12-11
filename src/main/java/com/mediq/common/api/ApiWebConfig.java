package com.mediq.common.api;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;
import org.springframework.web.servlet.config.annotation.PathMatchConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Web conventions every MediQ endpoint shares, so that controllers do not repeat them. */
@Configuration(proxyBeanMethods = false)
public class ApiWebConfig implements WebMvcConfigurer {

	/** Prefix of every endpoint (SRS 3.1.3.1). Controllers map paths relative to it. */
	public static final String API_PREFIX = "/api/v1";

	private final JsonMapper jsonMapper;

	public ApiWebConfig(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	/**
	 * A path prefix rather than a servlet context path, and only for our own controllers: framework endpoints such as
	 * Actuator stay outside the prefix that Nginx forwards to the public.
	 */
	@Override
	public void configurePathMatch(PathMatchConfigurer configurer) {
		configurer.addPathPrefix(API_PREFIX, HandlerTypePredicate.forBasePackage("com.mediq")
			.and(HandlerTypePredicate.forAnnotation(RestController.class)));
	}

	/**
	 * Trimming is installed on a copy of the mapper used for HTTP only, so JSON the application reads from elsewhere
	 * (database, cache, third parties) is never altered. The same copy is strict about types: the contract declares
	 * boolean, integer and string fields (SRS 3.1.4.4, REQ-DV-011), so {@code "true"}, {@code 1} or {@code 1.5} in the
	 * wrong place is a 422 INVALID_FORMAT rather than a silent conversion.
	 */
	@Override
	public void configureMessageConverters(HttpMessageConverters.ServerBuilder builder) {
		SimpleModule trimming = new SimpleModule("mediq-input-trimming")
			.addDeserializer(String.class, new TrimmingStringDeserializer());
		builder.withJsonConverter(new JacksonJsonHttpMessageConverter(jsonMapper.rebuild()
			.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
			.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
			.enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
			.addModule(trimming)
			.build()));
	}

}
