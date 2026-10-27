package dev.vdfrunrender.api;
import java.util.Map;
public interface EffectHandle { boolean isAlive(); void stop(); void pause(); void resume(); void updateParameters(Map<String,Double> parameters); }
