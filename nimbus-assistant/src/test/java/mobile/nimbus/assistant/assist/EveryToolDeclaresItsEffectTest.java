package mobile.nimbus.assistant.assist;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.annotation.Tool;

/** A rule of this codebase, kept by a test: nobody adds a tool without saying what it does to the world. */
class EveryToolDeclaresItsEffectTest {

    private static final List<Class<?>> TOOL_CLASSES = List.of(BillingTools.class, LeanBillingTools.class,
            PaymentTools.class);

    private static List<Method> tools() {
        return TOOL_CLASSES.stream()
            .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
            .filter(method -> method.isAnnotationPresent(Tool.class))
            .toList();
    }

    @Test
    void everyToolSaysWhetherItOnlyReadsOrChangesSomething() {
        assertThat(tools()).hasSize(5).allSatisfy(method -> assertThat(method.isAnnotationPresent(Effect.class))
            .as("%s.%s needs @Effect", method.getDeclaringClass().getSimpleName(), method.getName())
            .isTrue());
    }

    @Test
    void recordingAPaymentIsTheOnlyToolThatCannotBeUndone() {
        assertThat(tools()).filteredOn(method -> method.getAnnotation(Effect.class).value() == SideEffect.CANNOT_BE_UNDONE)
            .extracting(Method::getName)
            .containsExactly("recordPayment");
    }

    @Test
    void aToolThatCannotBeUndoneMustWaitForAPerson() {
        assertThat(tools()).filteredOn(method -> method.getAnnotation(Effect.class).value() == SideEffect.CANNOT_BE_UNDONE)
            .allSatisfy(method -> assertThat(method.getAnnotation(Tool.class).requiresConfirmation())
                .as("%s cannot be undone, so it needs requiresConfirmation = true", method.getName())
                .isTrue());
    }
}
