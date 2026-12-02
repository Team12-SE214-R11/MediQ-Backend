package com.mediq.common.api;

import java.beans.PropertyEditorSupport;

import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

/** Trims query, path and form values before they are validated (SRS 3.1.3.1). */
@ControllerAdvice
class TrimmingBindingAdvice {

	@InitBinder
	void trimStrings(WebDataBinder binder) {
		// A new editor per binder: property editors hold state and are not thread safe.
		binder.registerCustomEditor(String.class, new PropertyEditorSupport() {
			@Override
			public void setAsText(String text) {
				setValue(text == null ? null : text.strip());
			}
		});
	}

}
