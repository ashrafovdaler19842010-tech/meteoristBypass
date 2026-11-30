package zgoly.meteorist.modules;

import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import zgoly.meteorist.Meteorist;

public class ZSpeed extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();

    public enum Mode {
        PlayerHeadJump,
        VanillaSpeed,
        Bhop
    }

    private final Setting<Mode> mode = sgGeneral.add(new EnumSetting.Builder<Mode>()
            .name("mode")
            .description("PlayerHeadJump - спам головами под ноги. VanillaSpeed - пакетный спид.")
            .defaultValue(Mode.PlayerHeadJump)
            .build()
    );

    // --- PlayerHeadJump ---
    private final Setting<Integer> jumpBurst = sgGeneral.add(new IntSetting.Builder()
            .name("jump-burst")
            .description("Сколько раз ставить голову перед паузой.")
            .defaultValue(25)
            .min(10)
            .sliderMax(40)
            .visible(() -> mode.get() == Mode.PlayerHeadJump)
            .build()
    );

    private final Setting<Integer> pauseTicks = sgGeneral.add(new IntSetting.Builder()
            .name("pause-ticks")
            .description("Пауза между залпами (в тиках).")
            .defaultValue(4) // ~200ms
            .min(2)
            .sliderMax(10)
            .visible(() -> mode.get() == Mode.PlayerHeadJump)
            .build()
    );

    // --- VanillaSpeed ---
    private final Setting<Double> distancePerPacket = sgGeneral.add(new DoubleSetting.Builder()
            .name("distance-per-packet")
            .description("Дистанция за один пакет (для VanillaSpeed).")
            .defaultValue(10.0)
            .min(1.0)
            .sliderMax(20.0)
            .visible(() -> mode.get() == Mode.VanillaSpeed)
            .build()
    );

    private int burstCounter = 0;
    private int pauseCounter = 0;
    private int originalSlot = -1;

    public ZSpeed() {
        super(Meteorist.CATEGORY, "z-speed", "Speed bypass for Grim/SpaceTime (PlayerHeadJump / VanillaSpeed).");
    }

    @Override
    public void onActivate() {
        burstCounter = 0;
        pauseCounter = 0;
        originalSlot = -1;
    }

    @Override
    public void onDeactivate() {
        releaseSlot();
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.level == null) return;

        if (mode.get() == Mode.PlayerHeadJump) {
            handlePlayerHeadJump();
        } else if (mode.get() == Mode.VanillaSpeed) {
            handleVanillaSpeed();
        } else if (mode.get() == Mode.Bhop) {
            if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
                mc.options.keyJump.setDown(true);
            }
        }
    }

    // ==========================================================
    // РЕЖИМ 1: PLAYER HEAD JUMP (Спам головами с паузами)
    // ==========================================================
    private void handlePlayerHeadJump() {
        // Пауза между залпами
        if (pauseCounter > 0) {
            pauseCounter--;
            return;
        }

        // Ищем голову в хотбаре
        int headSlot = InvUtils.findInHotbar(stack -> stack.getItem() instanceof BlockItem &&
                stack.getItem().toString().contains("head")).slot();

        if (headSlot == -1) {
            // Если головы нет, пробуем любой блок (на случай если механика работает и с другими)
            headSlot = InvUtils.findInHotbar(stack -> stack.getItem() instanceof BlockItem).slot();
            if (headSlot == -1) return;
        }

        // Запоминаем слот
        if (originalSlot == -1) originalSlot = mc.player.getInventory().getSelectedSlot();

        // Свич на голову через пакет (Autoswitch)
        if (headSlot != mc.player.getInventory().getSelectedSlot()) {
            mc.player.getInventory().setSelectedSlot(headSlot);
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(headSlot));
        }

        // Вычисляем, куда ставить (под ноги, на один блок вперёд, если движемся)
        BlockPos underPos = mc.player.blockPosition().below();
        Direction face = Direction.UP;
        Vec3 hitVec;

        // Если мы в воздухе (прыгаем), ставим блок прямо под собой, чтобы оттолкнуться
        if (!mc.player.onGround()) {
            // Ставим блок на уровень ног (чтобы прыгнуть на 1.75)
            underPos = BlockPos.containing(mc.player.getX(), mc.player.getY() - 0.1, mc.player.getZ());
            // Ищем соседний блок, к которому можно прикрепить
            BlockPos support = findSupportBlock(underPos);
            if (support == null) {
                restoreSlot();
                return;
            }
            face = Direction.UP;
            hitVec = new Vec3(support.getX() + 0.5, support.getY() + 1.0, support.getZ() + 0.5);
            underPos = support;
        } else {
            // На земле просто ставим вперёд-вниз
            BlockPos forward = mc.player.blockPosition().relative(mc.player.getDirection());
            BlockPos support = findSupportBlock(forward);
            if (support == null) {
                restoreSlot();
                return;
            }
            face = Direction.UP;
            hitVec = new Vec3(support.getX() + 0.5, support.getY() + 1.0, support.getZ() + 0.5);
            underPos = support;
        }

        BlockHitResult hitResult = new BlockHitResult(hitVec, face, underPos, false);
        mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hitResult);
        mc.player.swing(InteractionHand.MAIN_HAND);

        // Сразу прыгаем, если на земле
        if (mc.player.onGround()) {
            mc.options.keyJump.setDown(true);
        }

        // Восстанавливаем слот (если нужно) или оставляем для следующего тика
        if (burstCounter % 2 == 0) {
            restoreSlot();
        }

        burstCounter++;
        if (burstCounter >= jumpBurst.get()) {
            burstCounter = 0;
            pauseCounter = pauseTicks.get();
            restoreSlot();
        }
    }

    private BlockPos findSupportBlock(BlockPos target) {
        // Ищем любой твёрдый блок рядом с целевой позицией
        BlockPos[] offsets = {target.below(), target.north(), target.south(), target.east(), target.west()};
        for (BlockPos pos : offsets) {
            if (mc.level.getBlockState(pos).isSolid()) {
                return pos;
            }
        }
        return null;
    }

    private void restoreSlot() {
        if (originalSlot != -1 && originalSlot != mc.player.getInventory().getSelectedSlot()) {
            mc.player.getInventory().setSelectedSlot(originalSlot);
            mc.getConnection().send(new ServerboundSetCarriedItemPacket(originalSlot));
        }
        originalSlot = -1;
    }

    private void releaseSlot() {
        if (originalSlot != -1 && mc.player != null) {
            restoreSlot();
        }
    }

    // ==========================================================
    // РЕЖИМ 2: VANILLA SPEED (Из Disabler)
    // ==========================================================
    private void handleVanillaSpeed() {
        if (mc.player.onGround() && mc.player.input.hasForwardImpulse()) {
            // Отправляем пакеты движения с большей дистанцией
            double dx = mc.player.getX() + mc.player.getDeltaMovement().x * distancePerPacket.get();
            double dy = mc.player.getY();
            double dz = mc.player.getZ() + mc.player.getDeltaMovement().z * distancePerPacket.get();

            mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(dx, dy, dz, mc.player.onGround()));
        }
    }
}
