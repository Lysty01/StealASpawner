package com.stealaspawner.core.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceRegistryTest {

    private static final ServiceKey<StringBuilder> BUFFER = ServiceKey.of("buffer", StringBuilder.class);
    private static final ServiceKey<Integer> NUMBER = ServiceKey.of("number", Integer.class);

    @Test
    void registeredServiceIsReturnedWithItsType() {
        ServiceRegistry registry = new ServiceRegistry();
        StringBuilder buffer = new StringBuilder("x");

        registry.register(BUFFER, buffer);

        StringBuilder found = registry.require(BUFFER);
        assertSame(buffer, found);
        assertEquals(Optional.of(buffer), registry.find(BUFFER));
        assertEquals(List.of(BUFFER), registry.keys());
    }

    @Test
    void missingRequiredServiceFailsWithItsName() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () -> new ServiceRegistry().require(BUFFER));

        assertTrue(error.getMessage().contains("buffer"), error.getMessage());
    }

    @Test
    void missingOptionalServiceIsEmpty() {
        assertEquals(Optional.empty(), new ServiceRegistry().find(NUMBER));
    }

    @Test
    void duplicateNameIsRefused() {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(BUFFER, new StringBuilder());

        assertThrows(IllegalStateException.class, () -> registry.register(BUFFER, new StringBuilder()));
        assertThrows(IllegalStateException.class, () -> registry.register(ServiceKey.of("buffer", Integer.class), 1));
    }

    @Test
    void lookupWithTheWrongTypeIsRefused() {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(BUFFER, new StringBuilder());

        assertThrows(IllegalStateException.class, () -> registry.find(ServiceKey.of("buffer", String.class)));
    }

    @Test
    void registrationAfterLockIsRefusedButLookupsStillWork() {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(BUFFER, new StringBuilder());
        registry.lock();

        assertTrue(registry.isLocked());
        assertThrows(IllegalStateException.class, () -> registry.register(NUMBER, 1));
        assertTrue(registry.contains(BUFFER));
    }

    @Test
    void clearRemovesEverythingAndClosesTheRegistry() {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(BUFFER, new StringBuilder());

        registry.clear();
        registry.clear();

        assertFalse(registry.contains(BUFFER));
        assertEquals(List.of(), registry.keys());
        assertThrows(IllegalStateException.class, () -> registry.register(NUMBER, 1));
    }

    @Test
    void keysAreAnImmutableCopy() {
        ServiceRegistry registry = new ServiceRegistry();
        registry.register(BUFFER, new StringBuilder());

        assertThrows(UnsupportedOperationException.class, () -> registry.keys().clear());
        assertEquals(1, registry.keys().size());
    }
}
