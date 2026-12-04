package com.x4yi.automata.manhunt;
public final class LocalInferenceSelfTest {
    private static void must(boolean condition){if(!condition)throw new AssertionError();}
    public static void main(String[] args){
        must(!SurvivorLocalInference.allowed(null,"qwen2.5:3b"));
        must(!SurvivorLocalInference.allowed("false","qwen2.5:3b"));
        must(SurvivorLocalInference.allowed("true","qwen2.5:3b"));
        must(!SurvivorLocalInference.allowed("true","qwen2.5:7b"));
        must(!SurvivorLocalInference.allowed("true","qwen3-coder:30b"));
        must(!SurvivorLocalInference.allowed("true","qwen2.5:3b-cloud"));
        must(!SurvivorLocalInference.allowed("true","https://api.openai.com"));
        must(!SurvivorLocalInference.allowed("true",null));
        System.out.println("Local inference allowlist: 8 checks passed");
    }
}
