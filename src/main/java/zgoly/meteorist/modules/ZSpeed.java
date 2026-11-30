package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        ShulkerOpenSpeed,
        ShulkerJumpStrafe,
        AirBuffer
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("ShulkerOpenSpeed — бег с открытым шалкером. ShulkerJumpStrafe — прыжок+стрейф с GUI. AirBuffer — накопление импульса в прыжке (мой метод).")
            .defaultValue(Mode.ShulkerOpenSpeed)
            .build()
    );

    // --- Общие настройки ---
    private final Setting<Double> speedMultiplier = sgGeneral.add(new DoubleSetting.Builder()
            .name("speed-multiplier")
            .description("Множитель скорости.")
            .defaultValue(1.2)
            .min(1.0)
            .sliderMax(1.5)
            .visible(() -> mode.get() != Mode.AirBuffer)
            .build()
    );

    private final Setting<Integer> openDelay = sgGeneral.add(new IntSetting.Builder()
            .name("open-delay")
            .description("Задержка перед началом движения после открытия шалкера.")
            .defaultValue(2)
            .min(0)
            .sliderMax(10)
            .visible(() -> mode.get() != Mode.AirBuffer)
            .build()
    );

    // --- AirBuffer ---
    private final Setting<Double> bufferRate = sgGeneral.add(new DoubleSetting.Builder()
            .name("buffer-rate")
            .description("Скорость накопления импульса за тик (AirBuffer).")
            .defaultValue(0.08)
            .min(0.01)
            .sliderMax(0.3)
            .visible(() -> mode.get() == Mode.AirBuffer)
            .build()
    );

    private final Setting<Integer> bufferTicks = sgGeneral.add(new IntSetting.Builder()
            .name("buffer-ticks")
            .description("Сколько тиков накапливать импульс перед выбросом (AirBuffer).")
            .defaultValue(5)
            .min(3)
            .sliderMax(10)
            .visible(() -> mode.get() == Mode.AirBuffer)
            .build()
    );

    private final Setting<Boolean> releaseAtApex = sgGeneral.add(new BoolSetting.Builder()
            .name("release-at-apex")
            .description("Выбрасывать импульс только на пике прыжка (AirBuffer).")
            .defaultValue(true)
            .visible(() -> mode.get() == Mode.AirBuffer)
            .build()
    );

    // --- Состояние ---
    private boolean shulkerOpen = false;
    private int delayTicks = 0;

    // AirBuffer
    private double bufferedX = 0;
    private double bufferedZ = 0;
    private int bufferTickCounter = 0;
    private boolean bufferReleased = false;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Shulker-GUI and AirBuffer speed bypass attempts.");
    }

    @Override
    public void onActivate() {
        shulkerOpen = false;
        delayTicks = 0;
        bufferedX = 0;
        bufferedZ = 0;
        bufferTickCounter = 0;
        bufferReleased = false;
    }

    @Override
    public void onDeactivate() {
        // Безопасно закрываем контейнер, если он открыт
        if (mc.player != null) {
            try {
                mc.player.closeContainer();
            } catch (Exception ignored) {}
        }
        shulkerOpen = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        if (mode.get() == Mode.AirBuffer) {
            handleAirBuffer();
            return;
        }

        if (!shulkerOpen) {
            tryOpenShulker();
            return;
        }

        if (delayTicks > 0) {
            delayTicks--;
            return;
        }

        if (mode.get() == Mode.ShulkerOpenSpeed) {
            handleOpenSpeed();
        } else if (mode.get() == Mode.ShulkerJumpStrafe) {
            handleJumpStrafe();
        }
    }

    // ==========================================================
    // Открытие шалкера
    // ==========================================================
    private void tryOpenShulker() {
        int shulkerSlot = InvUtils.findInHotbar(stack -> stack.is(Items.SHULKER_BOX)).slot();
        if (shulkerSlot == -1) return;

        InvUtils.swap(shulkerSlot, true);
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        InvUtils.swapBack();

        shulkerOpen = true;
        delayTicks = openDelay.get();
    }

    // ==========================================================
    // Режим 1: бег с открытым шалкером
    // ==========================================================
    private void handleOpenSpeed() {
        if (!mc.player.input.hasForwardImpulse()) return;
        double mult = speedMultiplier.get();
        Vec3 delta = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(delta.x * mult, delta.y, delta.z * mult);
    }

    // ==========================================================
    // Режим 2: прыжок + стрейф с открытым шалкером
    // ==========================================================
    private void handleJumpStrafe() {
        if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
            mc.player.jumpFromGround();
        }
        if (!mc.player.onGround() && mc.player.getDeltaMovement().y < 0) {
            double mult = speedMultiplier.get();
            Vec3 delta = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(delta.x * mult, delta.y, delta.z * mult);
        }
    }

    // ==========================================================
    // РЕЖИМ 3: AIR BUFFER (мой собственный метод)
    // ==========================================================
    // Идея: во время подъёма прыжка накапливаем горизонтальный импульс,
    // не применяя его. На пике (или по истечении N тиков) выбрасываем всё
    // одним залпом. Grim ожидает равномерное ускорение по тикам —
    // единый выброс на пике выглядит как «инерция стрейфа», а не как читы.
    private void handleAirBuffer() {
        if (mc.player.onGround()) {
            bufferedX = 0;
            bufferedZ = 0;
            bufferTickCounter = 0;
            bufferReleased = false;
            return;
        }

        // Накапливаем только во время подъёма
        if (mc.player.getDeltaMovement().y > 0 && !bufferReleased) {
            bufferTickCounter++;

            Vec3 look = mc.player.getLookAngle();
            bufferedX += look.x * bufferRate.get();
            bufferedZ += look.z * bufferRate.get();

            boolean shouldRelease;
            if (releaseAtApex.get()) {
                // Условие выброса: набрали достаточно тиков И достигли пика
                shouldRelease = bufferTickCounter >= bufferTicks.get()
                        && Math.abs(mc.player.getDeltaMovement().y) < 0.05;
            } else {
                // Просто по количеству тиков
                shouldRelease = bufferTickCounter >= bufferTicks.get();
            }

            if (shouldRelease) {
                Vec3 delta = mc.player.getDeltaMovement();
                mc.player.setDeltaMovement(
                        delta.x + bufferedX,
                        delta.y,
                        delta.z + bufferedZ
                );
                bufferReleased = true;
            }
        }
    }
}
