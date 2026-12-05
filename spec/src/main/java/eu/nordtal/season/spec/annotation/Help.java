package eu.nordtal.season.spec.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Sets the optional guidance that Steward shows behind a help button beside the name of a setting.
 *
 * The schema refuses it beside {@link Explain @Explain} or {@link NoExplanationNeeded @NoExplanationNeeded}.
 * Written for nordtal.eu, not part of Spec.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Help {

    String value();
}
