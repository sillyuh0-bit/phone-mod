package dev.phonemod.relay.plugin;

import dev.phonemod.relay.RelayServer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class RelayPlugin extends JavaPlugin {
   private RelayServer relay;

   public void onEnable() {
      try {
         this.relay = new RelayServer(this.getDataFolder().toPath(), 25036);
      } catch (Exception var2) {
         this.getLogger().severe("Could not start the phone relay: " + var2);
         return;
      }

      Thread t = new Thread(
         () -> {
            try {
               this.relay.run();
            } catch (Exception var2x) {
               this.getLogger()
                  .severe(
                     "Phone relay stopped: "
                        + var2x
                        + "  (Is port "
                        + this.relay.port()
                        + " allocated to this server? Set it in plugins/PhoneRelay/relay.properties)"
                  );
            }
         },
         "phone-relay"
      );
      t.setDaemon(true);
      t.start();
      this.getLogger().info("Phone relay starting on port " + this.relay.port() + ". Phones connect to <this server's address>:" + this.relay.port());
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (this.relay != null && this.relay.gram != null) {
         if (args.length < 2) {
            sender.sendMessage("/phonerelay deletepost <post id>  - remove one Gram post");
            sender.sendMessage("/phonerelay clearposts <player>  - remove all of a player's Gram posts");
            sender.sendMessage("/phonerelay gramban <player>  - stop / allow a player posting on Gram");
            return true;
         } else {
            String var5 = args[0].toLowerCase();
            switch (var5) {
               case "deletepost":
                  sender.sendMessage(this.relay.gram.deletePost(args[1]) ? "Post deleted." : "No post with that id.");
                  break;
               case "clearposts":
               case "gramban":
                  String uuid = this.relay.store.uuidByName(args[1]);
                  if (uuid == null) {
                     sender.sendMessage("No phone user called " + args[1] + ".");
                     return true;
                  }

                  if (args[0].equalsIgnoreCase("clearposts")) {
                     sender.sendMessage("Removed " + this.relay.gram.clear(uuid) + " posts by " + args[1] + ".");
                  } else {
                     sender.sendMessage(args[1] + (this.relay.gram.toggleBan(uuid) ? " can no longer post on Gram." : " can post on Gram again."));
                  }
                  break;
               default:
                  sender.sendMessage("Unknown: " + args[0]);
            }

            return true;
         }
      } else {
         sender.sendMessage("The phone relay isn't running.");
         return true;
      }
   }

   public void onDisable() {
      if (this.relay != null) {
         this.relay.stop();
      }
   }
}
