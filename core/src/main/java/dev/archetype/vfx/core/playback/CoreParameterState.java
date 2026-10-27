package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;


import java.util.*;
import static dev.archetype.vfx.core.Model.*;

import static dev.archetype.vfx.core.validation.JsonValidation.require;


/** Owns parameter values, staging storage, version and expression workspace; public reads keep their existing copy/view contracts. */
final class CoreParameterState {
    private final CorePlaybackContext context;
    long parameterVersion=0;
    final double[] parameterValues;
    final double[] parameterScratch;
    final double[] exprStack;
    final Map<String, Double> activeParameters=new LinkedHashMap<>();
    CoreParameterState(CorePlaybackContext context) {
        this.context=context;
        Definition definition=context.definition;
        this.activeParameters.putAll(definition.defaultParameters());
        ParameterLayout layout = definition.parameterLayout();
        int paramCount = layout.size();
        this.parameterValues = new double[paramCount];
        this.parameterScratch = new double[paramCount];
        for (int i = 0; i < paramCount; i++) {
            this.parameterValues[i] = layout.slot(i).defaultValue();
        }
        for (var entry : definition.defaultParameters().entrySet()) {
            int idx = layout.indexOf(entry.getKey());
            if (idx >= 0) {
                this.parameterValues[idx] = entry.getValue();
            }
        }
        this.exprStack = new double[256];
    }

    Map<String, Double> activeParameters() { return Collections.unmodifiableMap(this.activeParameters); }

    long parameterVersion() { return this.parameterVersion; }

    double[] parameterValues() { return this.parameterValues.clone(); }

    double parameter(int slot) {
        if (slot >= 0 && slot < this.parameterValues.length) {
            return this.parameterValues[slot];
        }
        throw new IndexOutOfBoundsException("Slot index out of range: " + slot);
    }

    double parameter(String name, double defaultValue) {
        int slot = this.context.definition.parameterLayout().indexOf(name);
        if (slot >= 0) {
            return this.parameterValues[slot];
        }
        return defaultValue;
    }
}
