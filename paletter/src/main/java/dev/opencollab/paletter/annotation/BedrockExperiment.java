package dev.opencollab.paletter.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a component that a captured Bedrock Dedicated Server does not send in a world without experiments and sends with this
 * experiment toggle on, in some versions; the component's Javadoc names them. See the constants of
 * {@code BedrockExperiments}, and enable one with {@code VanillaContent#experiments(String...)}.
 * <p>
 * This is separate from {@link Experimental}: that one means the Paletter API itself may change.
 *
 * @since 1.0.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface BedrockExperiment {
    /**
     * The experiment toggle of the component.
     *
     * @return the toggle id, one of the constants of {@code BedrockExperiments}, e.g. {@code upcoming_creator_features}
     */
    String value();
}
