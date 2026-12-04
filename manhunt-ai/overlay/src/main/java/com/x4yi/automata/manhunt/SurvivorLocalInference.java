package com.x4yi.automata.manhunt;
/** ManhuntAI 2.2 gameplay works without Ollama. A lightweight local model is opt-in. */
final class SurvivorLocalInference {
    static final String MODEL="qwen2.5:3b";
    private SurvivorLocalInference(){}
    static boolean allowed(String enabled,String model){
        return "true".equalsIgnoreCase(enabled)&&MODEL.equals(model);
    }
}
