package com.x4yi.automata.manhunt;
import java.util.regex.*;
/** Imperative reconnaissance requests must take precedence over a report prefix. */
public final class SurvivorReconPolicy {
    private static final Pattern ORDER=Pattern.compile("(?iu)(?:вед(?:и|ите)\\s+(?:за\\s+ним\\s+)?наблюдение|наблюда(?:й|йте)\\s+за|след(?:и|ите)\\s+за|отслежива(?:й|йте)|держ(?:и|ите)\\s+(?:его|цель)\\s+в\\s+поле\\s+зрения)");
    private static final Pattern NAME=Pattern.compile("(?iu)(?:игрок(?:а|ом|у)?\\s+|наблюда(?:й|йте)\\s+за\\s+|след(?:и|ите)\\s+за\\s+|отслежива(?:й|йте)\\s+)([a-z0-9_]{1,16})(?![a-z0-9_])");
    private SurvivorReconPolicy(){}
    static boolean requested(String s){return s!=null&&ORDER.matcher(s).find()&&!s.matches("(?isu).*(?:не\\s+(?:веди|ведите|наблюдай|наблюдайте|следи|следите|отслеживай|отслеживайте)).*");}
    static String name(String s){if(s==null)return "";var m=NAME.matcher(s);return m.find()?m.group(1):"";}
    static double minimum(){return 40;}
    static double maximum(){return 75;}
    static boolean retreat(double distance){return distance<minimum();}
}
