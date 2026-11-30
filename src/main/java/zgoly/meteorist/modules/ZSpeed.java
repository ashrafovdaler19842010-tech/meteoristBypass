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
        ShulkerJumpStrafe
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("ShulkerOpenSpeed — просто бег с открытым шалкером. ShulkerJumpStrafe — открыть, прыгнуть и стрейфить.")
            .defaultValue(Mode.ShulkerOpenSpeed)
            .build()
    );

    // --- Общие настройки ---
    private final Setting<Double> speedMultiplier = sgGeneral.add(new DoubleSetting.Builder()
            .name("speed-multiplier")
            .description("Множитель скорости при открытом шалкере.")
            .defaultValue(1.2)
            .min(1.0)
            .sliderMax(1.5)
            .build()
    );

    private final Setting<Integer> openDelay = sgGeneral.add(new IntSetting.Builder()
            .name("open-delay")
            .description("Задержка перед началом движения после открытия шалкера (в тиках).")
            .defaultValue(2)
            .min(0)
            .sliderMax(10)
            .build()
    );

    private boolean shulkerOpen = false;
    private int delayTicks = 0;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Shulker-GUI speed bypass attempt for Grim.");
    }

    @Override
    public void onActivate() {
        shulkerOpen = false;
        delayTicks = 0;
    }

    @Override
    public void onDeactivate() {
        // При выключении модуля закрываем интерфейс, если он был открыт
        if (mc.player != null && mc.screen != null) {
            mc.player.closeContainer();
        }
        shulkerOpen = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        // 1. Открываем шалкер, если он ещё не открыт
        if (!shulkerOpen) {
            tryOpenShulker();
            return; // Ждём, пока шалкер откроется, прежде чем начать движение
        }

        // 2. Если шалкер открыт, но мы только что его открыли — ждём delayTicks
        if (delayTicks > 0) {
            delayTicks--;
            return;
        }

        // 3. Применяем движение в зависимости от выбранного режима
        if (mode.get() == Mode.ShulkerOpenSpeed) {
            handleOpenSpeed();
        } else if (mode.get() == Mode.ShulkerJumpStrafe) {
            handleJumpStrafe();
        }
    }

    // ==========================================================
    // Открытие шалкера (GUI)
    // ==========================================================
    private void tryOpenShulker() {
        // Ищем шалкер в хотбаре
        int shulkerSlot = InvUtils.findInHotbar(stack -> stack.is(Items.SHULKER_BOX)).slot();
        if (shulkerSlot == -1) {
            // Если шалкера нет, модуль бесполезен
            return;
        }

        // Свитч на шалкер
        InvUtils.swap(shulkerSlot, true);

        // Отправляем пакет использования предмета (правый клик)
        // Это должно открыть интерфейс шалкера на клиенте и сервере.
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);

        // Возвращаем слот (хотя для GUI это не критично, но чисто для порядка)
        InvUtils.swapBack();

        // Помечаем, что шалкер открыт, и запускаем задержку
        shulkerOpen = true;
        delayTicks = openDelay.get();
    }

    // ==========================================================
    // Режим 1: Просто бег с открытым шалкером
    // ==========================================================
    private void handleOpenSpeed() {
        if (!mc.player.input.hasForwardImpulse()) return;

        // Ускоряем горизонтальное движение
        double mult = speedMultiplier.get();
        Vec3 delta = mc.player.getDeltaMovement();
        mc.player.setDeltaMovement(delta.x * mult, delta.y, delta.z * mult);
    }

    // ==========================================================
    // Режим 2: Прыжок и стрейф с открытым шалкером
    // ==========================================================
    private void handleJumpStrafe() {
        // Если мы на земле и есть вход вперёд — прыгаем
        if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
            mc.player.jumpFromGround();
        }

        // Если мы в воздухе и падаем — ускоряем горизонтальное движение (стрейф)
        if (!mc.player.onGround() && mc.player.getDeltaMovement().y < 0) {
            double mult = speedMultiplier.get();
            Vec3 delta = mc.player.getDeltaMovement();
            mc.player.setDeltaMovement(delta.x * mult, delta.y, delta.z * mult);
        }
    }
}
