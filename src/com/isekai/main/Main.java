package com.isekai.main;

import com.isekai.botcommands.BotCommands;
import com.isekai.gamestate.GameState;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Activity;
import net.dv8tion.jda.api.requests.GatewayIntent;

import java.util.EnumSet;

public class   Main {
    public static void main(String[] args) throws Exception {
        GameState state = new GameState();

        JDA jda = JDABuilder.createDefault(
                        BotConfig.TOKEN,
                        EnumSet.of(
                                GatewayIntent.GUILD_MESSAGES,
                                GatewayIntent.MESSAGE_CONTENT,
                                GatewayIntent.GUILD_MEMBERS
                        )
                )
                .setActivity(Activity.playing("Isekai MMO ⚔ | !help"))
                .addEventListeners(new BotCommands(state))
                .build();

        jda.awaitReady();
        System.out.println("Bot lancé !");
    }
}
