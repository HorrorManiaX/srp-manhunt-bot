package com.x4yi.automata.manhunt;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandException;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
public final class SurvivorReinforceCommand extends CommandBase {
    @Override public String getName(){return "reinforce";}
    @Override public String getUsage(ICommandSender sender){return "/reinforce";}
    @Override public int getRequiredPermissionLevel(){return 2;}
    @Override public void execute(MinecraftServer server,ICommandSender sender,String[] args)throws CommandException{
        if(args.length!=0)throw new CommandException(getUsage(sender));
        SurvivorService.INSTANCE.execute(server,sender,new String[]{"reinforce"});
    }
}
