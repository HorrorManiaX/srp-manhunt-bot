package com.x4yi.automata.manhunt;
/** Staff requests must be authenticated outside of text classification. */
final class SurvivorStaffChat {
    enum Request { NONE, LOCATION, HELP, RESUME }
    static Request parse(String raw){
        String q=SurvivorChatPolicy.normalize(raw);
        if(q.matches(".*(?:где ты|ты где|где находишься|координат|кординат|кинь корды|скинь корды|светить место|светить координаты).*"))return Request.LOCATION;
        if(q.matches(".*(?:помоги|помогай|помогаешь|помощь|прикрой|спаси|выручи|иди ко мне|подойди ко мне|за мной|следуй за мной).*"))return Request.HELP;
        if(q.matches(".*(?:делай что нибудь|делай хоть что|хватит стоять|не стой на месте|продолжай работать|возобнови работу).*"))return Request.RESUME;
        return Request.NONE;
    }
}
