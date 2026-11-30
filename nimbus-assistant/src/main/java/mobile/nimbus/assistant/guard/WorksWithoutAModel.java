package mobile.nimbus.assistant.guard;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On an address of this service that stays open while the switch for every model is off: reading what
 * became of a request, a person's decision, the switches themselves. Every address without this is
 * shut by that switch, so an address that somebody adds is shut until somebody decides that it need not be.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ ElementType.METHOD, ElementType.TYPE })
public @interface WorksWithoutAModel {
}
