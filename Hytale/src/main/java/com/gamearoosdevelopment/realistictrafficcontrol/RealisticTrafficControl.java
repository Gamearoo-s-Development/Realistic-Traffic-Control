package com.gamearoosdevelopment.realistictrafficcontrol;

import com.gamearoosdevelopment.realistictrafficcontrol.component.ControlBox;
import com.gamearoosdevelopment.realistictrafficcontrol.component.CrossingDevice;
import com.gamearoosdevelopment.realistictrafficcontrol.component.CrossingRelay;
import com.gamearoosdevelopment.realistictrafficcontrol.component.PedestrianButton;
import com.gamearoosdevelopment.realistictrafficcontrol.component.Shunt;
import com.gamearoosdevelopment.realistictrafficcontrol.component.SignData;
import com.gamearoosdevelopment.realistictrafficcontrol.component.StreetLight;
import com.gamearoosdevelopment.realistictrafficcontrol.component.TrafficLight;
import com.gamearoosdevelopment.realistictrafficcontrol.component.TrafficSensor;
import com.gamearoosdevelopment.realistictrafficcontrol.interaction.UseBlockInteraction;
import com.gamearoosdevelopment.realistictrafficcontrol.interaction.UseToolInteraction;
import com.gamearoosdevelopment.realistictrafficcontrol.system.ControlBoxSystem;
import com.gamearoosdevelopment.realistictrafficcontrol.system.CrossingRelaySystem;
import com.gamearoosdevelopment.realistictrafficcontrol.system.StreetLightSystem;
import com.hypixel.hytale.component.ComponentRegistryProxy;
import com.hypixel.hytale.server.core.modules.interaction.interaction.config.Interaction;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;

public class RealisticTrafficControl extends JavaPlugin {

    public static final String MODID = "realistictrafficcontrol";

    private static RealisticTrafficControl instance;

    public RealisticTrafficControl(JavaPluginInit init) {
        super(init);
        instance = this;
    }

    public static RealisticTrafficControl get() {
        return instance;
    }

    @Override
    protected void setup() {
        ComponentRegistryProxy<ChunkStore> blocks = getChunkStoreRegistry();
        TrafficLight.TYPE = blocks.registerComponent(TrafficLight.class, "RTC_TrafficLight", TrafficLight.CODEC);
        ControlBox.TYPE = blocks.registerComponent(ControlBox.class, "RTC_ControlBox", ControlBox.CODEC);
        PedestrianButton.TYPE = blocks.registerComponent(PedestrianButton.class, "RTC_PedestrianButton",
                PedestrianButton.CODEC);
        TrafficSensor.TYPE = blocks.registerComponent(TrafficSensor.class, "RTC_TrafficSensor", TrafficSensor.CODEC);
        CrossingRelay.TYPE = blocks.registerComponent(CrossingRelay.class, "RTC_CrossingRelay", CrossingRelay.CODEC);
        CrossingDevice.TYPE = blocks.registerComponent(CrossingDevice.class, "RTC_CrossingDevice",
                CrossingDevice.CODEC);
        Shunt.TYPE = blocks.registerComponent(Shunt.class, "RTC_Shunt", Shunt.CODEC);
        StreetLight.TYPE = blocks.registerComponent(StreetLight.class, "RTC_StreetLight", StreetLight.CODEC);
        SignData.TYPE = blocks.registerComponent(SignData.class, "RTC_Sign", SignData.CODEC);

        blocks.registerSystem(new ControlBoxSystem());
        blocks.registerSystem(new CrossingRelaySystem());
        blocks.registerSystem(new StreetLightSystem());

        getCodecRegistry(Interaction.CODEC)
                .register("RTC_UseBlock", UseBlockInteraction.class, UseBlockInteraction.CODEC)
                .register("RTC_UseTool", UseToolInteraction.class, UseToolInteraction.CODEC);

        RtcData.load();
        getLogger().atInfo().log("Realistic Traffic Control set up");
    }
}
