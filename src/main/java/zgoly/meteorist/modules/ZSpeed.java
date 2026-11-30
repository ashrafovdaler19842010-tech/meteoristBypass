package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        ShulkerHighJump,
        WaterSpeed,
        SpectateBypass
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("ShulkerHighJump — прыжок с шалкером. WaterSpeed — ускорение в воде. SpectateBypass — полёт после смерти.")
            .defaultValue(Mode.ShulkerHighJump)
            .build()
    );

    // --- ShulkerHighJump ---
    private final Setting<Integer> shulkerPlaceDelay = sgGeneral.add(new IntSetting.Builder()
            .name("shulker-place-delay")
            .description("Задержка между установкой шалкера и прыжком (в тиках).")
            .defaultValue(1)
            .min(1)
            .sliderMax(3)
            .visible(() -> mode.get() == Mode.ShulkerHighJump)
            .build()
    );

    // --- WaterSpeed ---
    private final Setting<Double> waterBoost = sgGeneral.add(new DoubleSetting.Builder()
            .name("water-boost")
            .description("Множитель скорости в воде.")
            .defaultValue(1.4)
            .min(1.0)
            .sliderMax(2.0)
            .visible(() -> mode.get() == Mode.WaterSpeed)
            .build()
    );

    // --- SpectateBypass ---
    private final Setting<Integer> spectateWindow = sgGeneral.add(new IntSetting.Builder()
            .name("spectate-window")
            .description("Сколько тиков после респавна пытаться использовать баг (SpectateBypass).")
            .defaultValue(40)
            .min(20)
            .sliderMax(100)
            .visible(() -> mode.get() == Mode.SpectateBypass)
            .build()
    );

    private int tickCounter = 0;
    private int shulkerWait = 0;
    private int spectateTicks = 0;
    private boolean waitingForShulker = false;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Grim bypass attempts via item/state exploits.");
    }

    @Override
    public void onActivate() {
        tickCounter = 0;
        shulkerWait = 0;
        spectateTicks = 0;
        waitingForShulker = false;
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        switch (mode.get()) {
            case ShulkerHighJump -> handleShulkerHighJump();
            case WaterSpeed -> handleWaterSpeed();
            case SpectateBypass -> handleSpectateBypass();
        }
    }

    // ==========================================================
    // 1. SHULKER HIGH JUMP (изменение коллизии через шалкер)
    // ==========================================================
    private void handleShulkerHighJump() {
        if (!mc.player.onGround()) {
            // Ждём, пока шалкер установится, затем прыгаем
            if (waitingForShulker) {
                if (shulkerWait > 0) {
                    shulkerWait--;
                } else {
                    mc.player.jumpFromGround();
                    waitingForShulker = false;
                }
            }
            return;
        }

        if (!mc.player.input.hasForwardImpulse()) return;

        // Ищем шалкер в хотбаре
        int shulkerSlot = InvUtils.findInHotbar(stack -> stack.is(Items.SHULKER_BOX)).slot();
        if (shulkerSlot == -1) return;

        // Свитч на шалкер через InvUtils (синхронизирует слот без крашей)
        InvUtils.swap(shulkerSlot, true);

        // Ставим шалкер вперёд-вниз, чтобы создать «ступеньку»
        BlockPos forward = mc.player.blockPosition().relative(mc.player.getDirection());
        BlockPos support = findSupportBlock(forward);
        if (support != null) {
            Vec3 hitVec = new Vec3(support.getX() + 0.5, support.getY() + 1.0, support.getZ() + 0.5);
            BlockHitResult hitResult = new BlockHitResult(hitVec, Direction.UP, support, false);
            mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hitResult);
        }

        InvUtils.swapBack();

        // Начинаем ожидание перед прыжком
        waitingForShulker = true;
        shulkerWait = shulkerPlaceDelay.get();
    }

    private BlockPos findSupportBlock(BlockPos target) {
        BlockPos[] offsets = {target.below(), target.north(), target.south(), target.east(), target.west()};
        for (BlockPos pos : offsets) {
            if (mc.level.getBlockState(pos).isSolid()) {
                return pos;
            }
        }
        return null;
    }

    // ==========================================================
    // 2. WATER SPEED (эксплуатация водной физики FunTime)
    // ==========================================================
    private void handleWaterSpeed() {
        if (!mc.player.isInWater()) return;

        // Ускоряем горизонтальное движение в воде.
        // Grim может не полностью симулировать коллизии в воде, особенно у стен.
        double boost = waterBoost.get();
        mc.player.setDeltaMovement(
                mc.player.getDeltaMovement().x * boost,
                mc.player.getDeltaMovement().y,
                mc.player.getDeltaMovement().z * boost
        );
    }

    // ==========================================================
    // 3. SPECTATE BYPASS (полёт после смерти)
    // ==========================================================
    private void handleSpectateBypass() {
        // Если игрок только что возродился (или умер), даём окно для полёта
        if (mc.player.isDeadOrDying()) {
            spectateTicks = spectateWindow.get();
            return;
        }

        if (spectateTicks > 0) {
            // В этом окне Grim может игнорировать проверки движения.
            // Позволяем игроку лететь вперёд с небольшой вертикальной поддержкой.
            if (mc.player.input.hasForwardImpulse()) {
                Vec3 look = mc.player.getLookAngle();
                mc.player.setDeltaMovement(
                        look.x * 0.5,
                        0.1, // небольшая компенсация гравитации
                        look.z * 0.5
                );
            }
            spectateTicks--;
        }
    }
}
