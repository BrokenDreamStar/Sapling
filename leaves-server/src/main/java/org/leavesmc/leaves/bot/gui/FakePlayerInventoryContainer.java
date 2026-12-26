/*
 * This file is part of Sapling, licensed under the MIT License (ported code).
 *
 * Ported from:
 * - Gugle Carpet Addition (GCA): https://github.com/Gu-ZT/gugle-carpet-addition
 *   Copyright (c) 2022 Gugle (MIT License)
 * - Carpet Org Addition (COA): https://github.com/fcsailboat/Carpet-Org-Addition
 *   Copyright (c) 2024 fcsailboat (MIT License)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package org.leavesmc.leaves.bot.gui;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import org.bukkit.Location;
import org.bukkit.craftbukkit.entity.CraftHumanEntity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.inventory.InventoryHolder;
import org.jspecify.annotations.Nullable;
import org.leavesmc.leaves.bot.ActionPack;
import org.leavesmc.leaves.bot.ActionPack.Action;
import org.leavesmc.leaves.bot.ActionPack.ActionType;
import org.leavesmc.leaves.util.ItemOverstackUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 54-slot GCA fake-player inventory & action control container, enhanced with
 * COA 26.3 safe button items and right-click actions (inventory sort & single attack/use).
 *
 * <p>Slot layout:
 * <ul>
 *   <li>{@code 0}: Stop All Actions (Left-click: stop all actions; Right-click: sort backpack + hotbar excluding selected mainhand)</li>
 *   <li>{@code 1..4}: Armor ({@code 1=HEAD, 2=CHEST, 3=LEGS, 4=FEET})</li>
 *   <li>{@code 5}: Attack Interval 12gt toggle</li>
 *   <li>{@code 6}: Attack Continuous toggle (Right-click: attack once)</li>
 *   <li>{@code 7}: Offhand ({@code EquipmentSlot.OFFHAND})</li>
 *   <li>{@code 8}: Use Continuous toggle (Right-click: use once)</li>
 *   <li>{@code 9..17}: Hotbar {@code 1..9} selector buttons</li>
 *   <li>{@code 18..44}: Main storage ({@code items[9..35]})</li>
 *   <li>{@code 45..53}: Hotbar items ({@code items[0..8]})</li>
 * </ul>
 */
public final class FakePlayerInventoryContainer implements Container {

    public static final int CONTAINER_SIZE = 54;
    private static final int ATTACK_INTERVAL_TICKS = 12;

    private final ServerPlayer player;
    private final ActionPack ap;
    private final List<HumanEntity> viewers = new ArrayList<>();
    private int maxStack = Container.MAX_STACK;

    private String builtLangTag = "";
    private ItemStack stopAllStack = ItemStack.EMPTY;
    private ItemStack attack12OnStack = ItemStack.EMPTY;
    private ItemStack attack12OffStack = ItemStack.EMPTY;
    private ItemStack attackContinuousOnStack = ItemStack.EMPTY;
    private ItemStack attackContinuousOffStack = ItemStack.EMPTY;
    private ItemStack useContinuousOnStack = ItemStack.EMPTY;
    private ItemStack useContinuousOffStack = ItemStack.EMPTY;
    private final ItemStack[] hotbarOnStacks = new ItemStack[9];
    private final ItemStack[] hotbarOffStacks = new ItemStack[9];

    private boolean attack12State;
    private boolean attackContinuousState;
    private boolean useContinuousState;
    private int selectedHotbarState = -1;
    private boolean executingButtonClick;

    private final NonNullList<ItemStack> activeButtons = NonNullList.withSize(13, ItemStack.EMPTY);

    public FakePlayerInventoryContainer(ServerPlayer player) {
        this.player = player;
        this.ap = player.actionPack;
        this.rebuildButtonTemplatesIfNeeded();
        this.syncButtons();
    }

    public ServerPlayer getPlayer() {
        return this.player;
    }

    public static boolean isButtonSlot(int slot) {
        return slot == 0 || slot == 5 || slot == 6 || slot == 8 || (slot >= 9 && slot <= 17);
    }

    private static int buttonIndexForSlot(int slot) {
        return switch (slot) {
            case 0 -> 0;
            case 5 -> 1;
            case 6 -> 2;
            case 8 -> 3;
            case 9, 10, 11, 12, 13, 14, 15, 16, 17 -> slot - 5;
            default -> -1;
        };
    }

    private static @Nullable EquipmentSlot equipmentSlotForGuiSlot(int slot) {
        return switch (slot) {
            case 1 -> EquipmentSlot.HEAD;
            case 2 -> EquipmentSlot.CHEST;
            case 3 -> EquipmentSlot.LEGS;
            case 4 -> EquipmentSlot.FEET;
            case 7 -> EquipmentSlot.OFFHAND;
            default -> null;
        };
    }

    private static int playerItemsIndexForGuiSlot(int slot) {
        if (slot >= 18 && slot <= 44) {
            return slot - 9;
        }
        if (slot >= 45 && slot <= 53) {
            return slot - 45;
        }
        return -1;
    }

    private void rebuildButtonTemplatesIfNeeded() {
        String lang = GcaTranslationHelper.currentLangTag();
        if (lang.equals(this.builtLangTag)) {
            return;
        }
        this.builtLangTag = lang;

        Component onArg = GcaTranslationHelper.tr("gca.button.on");
        Component offArg = GcaTranslationHelper.tr("gca.button.off");

        this.stopAllStack = GcaTranslationHelper.createButtonStack(
            0,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.stop_all", GcaTranslationHelper.OFF_STYLE),
            List.of(GcaTranslationHelper.tr(GcaTranslationHelper.KEY_STOP_RIGHT_SORT, GcaTranslationHelper.LORE_HINT_STYLE))
        );

        this.attack12OnStack = GcaTranslationHelper.createButtonStack(
            5,
            1,
            Items.BARRIER,
            GcaTranslationHelper.tr("gca.action.attack.interval.12", GcaTranslationHelper.ON_STYLE, onArg),
            List.of()
        );
        this.attack12OffStack = GcaTranslationHelper.createButtonStack(
            5,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.attack.interval.12", GcaTranslationHelper.OFF_STYLE, offArg),
            List.of()
        );

        List<Component> attackRightLore = List.of(
            GcaTranslationHelper.tr(GcaTranslationHelper.KEY_ATTACK_CONTINUOUS_RIGHT, GcaTranslationHelper.LORE_HINT_STYLE)
        );
        this.attackContinuousOnStack = GcaTranslationHelper.createButtonStack(
            6,
            1,
            Items.BARRIER,
            GcaTranslationHelper.tr("gca.action.attack.continuous", GcaTranslationHelper.ON_STYLE, onArg),
            attackRightLore
        );
        this.attackContinuousOffStack = GcaTranslationHelper.createButtonStack(
            6,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.attack.continuous", GcaTranslationHelper.OFF_STYLE, offArg),
            attackRightLore
        );

        List<Component> useRightLore = List.of(
            GcaTranslationHelper.tr(GcaTranslationHelper.KEY_USE_CONTINUOUS_RIGHT, GcaTranslationHelper.LORE_HINT_STYLE)
        );
        this.useContinuousOnStack = GcaTranslationHelper.createButtonStack(
            8,
            1,
            Items.BARRIER,
            GcaTranslationHelper.tr("gca.action.use.continuous", GcaTranslationHelper.ON_STYLE, onArg),
            useRightLore
        );
        this.useContinuousOffStack = GcaTranslationHelper.createButtonStack(
            8,
            1,
            Items.STRUCTURE_VOID,
            GcaTranslationHelper.tr("gca.action.use.continuous", GcaTranslationHelper.OFF_STYLE, offArg),
            useRightLore
        );

        for (int i = 0; i < 9; i++) {
            int num = i + 1;
            int guiSlot = 9 + i;
            Component hotbarTitle = GcaTranslationHelper.tr("gca.hotbar", GcaTranslationHelper.WHITE_BOLD_STYLE, num);
            this.hotbarOnStacks[i] = GcaTranslationHelper.createButtonStack(guiSlot, num, Items.BARRIER, hotbarTitle, List.of());
            this.hotbarOffStacks[i] = GcaTranslationHelper.createButtonStack(guiSlot, num, Items.STRUCTURE_VOID, hotbarTitle, List.of());
        }

        this.activeButtons.set(0, this.stopAllStack);
        this.activeButtons.set(1, this.attack12State ? this.attack12OnStack : this.attack12OffStack);
        this.activeButtons.set(2, this.attackContinuousState ? this.attackContinuousOnStack : this.attackContinuousOffStack);
        this.activeButtons.set(3, this.useContinuousState ? this.useContinuousOnStack : this.useContinuousOffStack);
        this.selectedHotbarState = -1;
    }

    public FakePlayerInventoryContainer selfUpdate() {
        this.rebuildButtonTemplatesIfNeeded();
        this.syncButtons();
        return this;
    }

    public void tick() {
        this.syncButtons();
    }

    public void syncButtons() {
        this.rebuildButtonTemplatesIfNeeded();

        Map<ActionType, Action> actions = this.ap.getActions();
        Action attack = actions.get(ActionType.ATTACK);
        boolean nextAttack12 = attack != null && !attack.done && !attack.isContinuous() && attack.limit == -1 && attack.interval == ATTACK_INTERVAL_TICKS;
        boolean nextAttackContinuous = attack != null && !attack.done && attack.isContinuous();

        Action use = actions.get(ActionType.USE);
        boolean nextUseContinuous = use != null && !use.done && use.isContinuous();

        if (this.attack12State != nextAttack12 || this.activeButtons.get(1).isEmpty()) {
            this.attack12State = nextAttack12;
            this.activeButtons.set(1, nextAttack12 ? this.attack12OnStack : this.attack12OffStack);
        }
        if (this.attackContinuousState != nextAttackContinuous || this.activeButtons.get(2).isEmpty()) {
            this.attackContinuousState = nextAttackContinuous;
            this.activeButtons.set(2, nextAttackContinuous ? this.attackContinuousOnStack : this.attackContinuousOffStack);
        }
        if (this.useContinuousState != nextUseContinuous || this.activeButtons.get(3).isEmpty()) {
            this.useContinuousState = nextUseContinuous;
            this.activeButtons.set(3, nextUseContinuous ? this.useContinuousOnStack : this.useContinuousOffStack);
        }

        int selected = this.player.getInventory().getSelectedSlot();
        if (this.selectedHotbarState != selected) {
            this.selectedHotbarState = selected;
            for (int i = 0; i < 9; i++) {
                this.activeButtons.set(4 + i, i == selected ? this.hotbarOnStacks[i] : this.hotbarOffStacks[i]);
            }
        }
    }

    public void onExternalAttackActionStart() {
        if (this.executingButtonClick) {
            return;
        }
        this.attack12State = false;
        this.attackContinuousState = false;
        this.activeButtons.set(1, this.attack12OffStack);
        this.activeButtons.set(2, this.attackContinuousOffStack);
    }

    public void onExternalUseActionStart() {
        if (this.executingButtonClick) {
            return;
        }
        this.useContinuousState = false;
        this.activeButtons.set(3, this.useContinuousOffStack);
    }

    public void handleButtonClick(int slot, boolean rightClick) {
        if (!isButtonSlot(slot)) {
            return;
        }
        this.executingButtonClick = true;
        try {
            switch (slot) {
                case 0 -> {
                    if (rightClick) {
                        this.sortFakePlayerInventory();
                    } else {
                        this.attack12State = false;
                        this.attackContinuousState = false;
                        this.useContinuousState = false;
                        this.ap.stopAll();
                    }
                }
                case 5 -> {
                    if (!rightClick) {
                        if (!this.attack12State) {
                            this.attackContinuousState = false;
                            this.attack12State = true;
                            this.ap.start(ActionType.ATTACK, Action.interval(ATTACK_INTERVAL_TICKS));
                        } else {
                            this.attack12State = false;
                            this.ap.start(ActionType.ATTACK, Action.once());
                        }
                    }
                }
                case 6 -> {
                    if (rightClick) {
                        this.attack12State = false;
                        this.attackContinuousState = false;
                        this.ap.start(ActionType.ATTACK, Action.once());
                    } else if (!this.attackContinuousState) {
                        this.attack12State = false;
                        this.attackContinuousState = true;
                        this.ap.start(ActionType.ATTACK, Action.continuous());
                    } else {
                        this.attackContinuousState = false;
                        this.ap.start(ActionType.ATTACK, Action.once());
                    }
                }
                case 8 -> {
                    if (rightClick) {
                        this.useContinuousState = false;
                        this.ap.start(ActionType.USE, Action.once());
                    } else if (!this.useContinuousState) {
                        this.useContinuousState = true;
                        this.ap.start(ActionType.USE, Action.continuous());
                    } else {
                        this.useContinuousState = false;
                        this.ap.start(ActionType.USE, Action.once());
                    }
                }
                default -> {
                    if (!rightClick && slot >= 9 && slot <= 17) {
                        int hotbarNum = slot - 8;
                        this.ap.setSlot(hotbarNum);
                    }
                }
            }
        } finally {
            this.executingButtonClick = false;
            this.syncButtons();
        }
    }

    /**
     * Ported from Carpet-Org-Addition 26.3 ({@code WithButtonPlayerInventory.SortableInventory} &
     * {@code SortableContainer}): sorts the fake player's 27 main storage slots ({@code 9..35})
     * followed by the 9 hotbar slots ({@code 0..8}), excluding the currently selected mainhand slot.
     */
    private void sortFakePlayerInventory() {
        NonNullList<ItemStack> nonEquipment = this.player.getInventory().getNonEquipmentItems();
        int selectedSlot = this.player.getInventory().getSelectedSlot();

        // Build combined slot order matching COA: storage [9..35], then hotbar [0..8] excluding selectedSlot.
        IntList targetSlots = new IntArrayList(35);
        for (int i = 9; i < 36; i++) {
            if (isSortableStack(nonEquipment.get(i))) {
                targetSlots.add(i);
            }
        }
        for (int i = 0; i < 9; i++) {
            if (i != selectedSlot && isSortableStack(nonEquipment.get(i))) {
                targetSlots.add(i);
            }
        }

        if (targetSlots.size() <= 1) {
            return;
        }

        List<ItemStack> working = new ArrayList<>(targetSlots.size());
        for (int i = 0; i < targetSlots.size(); i++) {
            working.add(nonEquipment.get(targetSlots.getInt(i)));
        }

        // Consolidate partial identical stacks before sorting.
        for (int i = 0; i < working.size(); i++) {
            ItemStack current = working.get(i);
            if (current.isEmpty() || isStackFull(current)) {
                continue;
            }
            int maxCount = ItemOverstackUtils.getItemStackMaxCount(current);
            for (int j = i + 1; j < working.size(); j++) {
                ItemStack candidate = working.get(j);
                if (candidate.isEmpty() || !ItemStack.isSameItemSameComponents(current, candidate)) {
                    continue;
                }
                int space = maxCount - current.getCount();
                if (space <= 0) {
                    break;
                }
                int move = Math.min(space, candidate.getCount());
                current.grow(move);
                candidate.shrink(move);
                if (candidate.isEmpty()) {
                    working.set(j, ItemStack.EMPTY);
                }
                if (current.getCount() >= maxCount) {
                    break;
                }
            }
        }

        working.sort(FakePlayerInventoryContainer::compareForSort);

        for (int i = 0; i < targetSlots.size(); i++) {
            ItemStack sorted = working.get(i);
            nonEquipment.set(targetSlots.getInt(i), sorted.isEmpty() ? ItemStack.EMPTY : sorted);
        }
        this.player.getInventory().setChanged();
    }

    private static boolean isSortableStack(ItemStack stack) {
        if (stack.isEmpty()) {
            return true;
        }
        if (stack.getCount() > ItemOverstackUtils.getItemStackMaxCount(stack)) {
            return false;
        }
        return !GcaTranslationHelper.isGcaButtonItem(stack);
    }

    private static boolean isStackFull(ItemStack stack) {
        int maxCount = ItemOverstackUtils.getItemStackMaxCount(stack);
        return maxCount <= 1 || stack.getCount() >= maxCount;
    }

    private static boolean isShulkerBoxItem(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (stack.is(Items.SHULKER_BOX)) {
            return true;
        }
        return stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }

    private static int compareForSort(ItemStack left, ItemStack right) {
        boolean leftEmpty = left.isEmpty();
        boolean rightEmpty = right.isEmpty();
        if (leftEmpty && rightEmpty) {
            return 0;
        }
        if (leftEmpty) {
            return 1;
        }
        if (rightEmpty) {
            return -1;
        }

        if (!left.is(right.getItem())) {
            boolean leftShulker = isShulkerBoxItem(left);
            boolean rightShulker = isShulkerBoxItem(right);
            if (leftShulker != rightShulker) {
                return leftShulker ? 1 : -1;
            }
            return compareItemIds(left.getItem(), right.getItem());
        }

        if (isShulkerBoxItem(left)) {
            int shulkerCmp = compareShulkerBoxContents(left, right);
            if (shulkerCmp != 0) {
                return shulkerCmp;
            }
        }

        int componentCmp = Integer.compare(left.getComponents().size(), right.getComponents().size());
        if (componentCmp != 0) {
            return componentCmp;
        }
        int countCmp = -Integer.compare(left.getCount(), right.getCount());
        if (countCmp != 0) {
            return countCmp;
        }
        return Integer.compare(ItemStack.hashItemAndComponents(left), ItemStack.hashItemAndComponents(right));
    }

    private static int compareShulkerBoxContents(ItemStack left, ItemStack right) {
        if (ItemStack.isSameItemSameComponents(left, right)) {
            return 0;
        }
        ShulkerSummary leftSummary = summarizeShulker(left);
        ShulkerSummary rightSummary = summarizeShulker(right);

        if (leftSummary.empty() != rightSummary.empty()) {
            return leftSummary.empty() ? 1 : -1;
        }
        if (leftSummary.empty()) {
            return 0;
        }

        boolean leftSingle = leftSummary.singleItem() != null;
        boolean rightSingle = rightSummary.singleItem() != null;
        if (leftSingle != rightSingle) {
            return leftSingle ? -1 : 1;
        }
        if (leftSingle) {
            int idCmp = compareItemIds(Objects.requireNonNull(leftSummary.singleItem()), Objects.requireNonNull(rightSummary.singleItem()));
            if (idCmp != 0) {
                return idCmp;
            }
        }
        return -Integer.compare(leftSummary.totalCount(), rightSummary.totalCount());
    }

    private record ShulkerSummary(boolean empty, @Nullable Item singleItem, int totalCount) {
    }

    private static ShulkerSummary summarizeShulker(ItemStack shulker) {
        ItemContainerContents contents = shulker.get(DataComponents.CONTAINER);
        if (contents == null || contents == ItemContainerContents.EMPTY) {
            return new ShulkerSummary(true, null, 0);
        }
        int total = 0;
        Item single = null;
        boolean mixed = false;
        for (Optional<ItemStackTemplate> opt : contents.items) {
            if (opt.isEmpty()) {
                continue;
            }
            ItemStackTemplate template = opt.get();
            Item item = template.item().value();
            total += template.count();
            if (!mixed) {
                if (single == null) {
                    single = item;
                } else if (single != item) {
                    mixed = true;
                    single = null;
                }
            }
        }
        if (total == 0) {
            return new ShulkerSummary(true, null, 0);
        }
        return new ShulkerSummary(false, mixed ? null : single, total);
    }

    private static int compareItemIds(Item left, Item right) {
        return BuiltInRegistries.ITEM.getKey(left).toString().compareTo(BuiltInRegistries.ITEM.getKey(right).toString());
    }

    @Override
    public int getContainerSize() {
        return CONTAINER_SIZE;
    }

    @Override
    public boolean isEmpty() {
        for (ItemStack stack : this.player.getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty()) {
                return false;
            }
        }
        return this.player.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
            && this.player.getItemBySlot(EquipmentSlot.CHEST).isEmpty()
            && this.player.getItemBySlot(EquipmentSlot.LEGS).isEmpty()
            && this.player.getItemBySlot(EquipmentSlot.FEET).isEmpty()
            && this.player.getItemBySlot(EquipmentSlot.OFFHAND).isEmpty();
    }

    @Override
    public ItemStack getItem(int slot) {
        int buttonIndex = buttonIndexForSlot(slot);
        if (buttonIndex >= 0) {
            return this.activeButtons.get(buttonIndex);
        }
        EquipmentSlot equipmentSlot = equipmentSlotForGuiSlot(slot);
        if (equipmentSlot != null) {
            return this.player.getItemBySlot(equipmentSlot);
        }
        int itemIndex = playerItemsIndexForGuiSlot(slot);
        if (itemIndex >= 0) {
            return this.player.getInventory().getNonEquipmentItems().get(itemIndex);
        }
        return ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItem(int slot, int count) {
        if (isButtonSlot(slot) || count <= 0) {
            return ItemStack.EMPTY;
        }
        EquipmentSlot equipmentSlot = equipmentSlotForGuiSlot(slot);
        if (equipmentSlot != null) {
            ItemStack current = this.player.getItemBySlot(equipmentSlot);
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            ItemStack split = current.split(count);
            if (current.isEmpty()) {
                this.player.setItemSlot(equipmentSlot, ItemStack.EMPTY);
            }
            this.player.detectEquipmentUpdates();
            this.setChanged();
            return split;
        }
        int itemIndex = playerItemsIndexForGuiSlot(slot);
        if (itemIndex >= 0) {
            ItemStack removed = ContainerHelper.removeItem(this.player.getInventory().getNonEquipmentItems(), itemIndex, count);
            if (!removed.isEmpty()) {
                this.setChanged();
            }
            return removed;
        }
        return ItemStack.EMPTY;
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        if (isButtonSlot(slot)) {
            return ItemStack.EMPTY;
        }
        EquipmentSlot equipmentSlot = equipmentSlotForGuiSlot(slot);
        if (equipmentSlot != null) {
            ItemStack previous = this.player.getItemBySlot(equipmentSlot);
            if (previous.isEmpty()) {
                return ItemStack.EMPTY;
            }
            this.player.setItemSlot(equipmentSlot, ItemStack.EMPTY);
            this.player.detectEquipmentUpdates();
            return previous;
        }
        int itemIndex = playerItemsIndexForGuiSlot(slot);
        if (itemIndex >= 0) {
            NonNullList<ItemStack> items = this.player.getInventory().getNonEquipmentItems();
            ItemStack previous = items.get(itemIndex);
            if (previous.isEmpty()) {
                return ItemStack.EMPTY;
            }
            items.set(itemIndex, ItemStack.EMPTY);
            return previous;
        }
        return ItemStack.EMPTY;
    }

    @Override
    public void setItem(int slot, ItemStack itemStack) {
        if (isButtonSlot(slot)) {
            return;
        }
        EquipmentSlot equipmentSlot = equipmentSlotForGuiSlot(slot);
        if (equipmentSlot != null) {
            this.player.setItemSlot(equipmentSlot, itemStack);
            this.player.detectEquipmentUpdates();
            this.setChanged();
            return;
        }
        int itemIndex = playerItemsIndexForGuiSlot(slot);
        if (itemIndex >= 0) {
            this.player.getInventory().getNonEquipmentItems().set(itemIndex, itemStack);
            this.setChanged();
        }
    }

    @Override
    public void setChanged() {
        this.player.getInventory().setChanged();
    }

    @Override
    public boolean stillValid(Player viewer) {
        return this.player.isAlive()
            && !this.player.isRemoved()
            && viewer.level() == this.player.level()
            && viewer.distanceToSqr(this.player) <= 64.0;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack itemStack) {
        return !isButtonSlot(slot);
    }

    @Override
    public boolean canTakeItem(Container into, int slot, ItemStack itemStack) {
        return !isButtonSlot(slot);
    }

    @Override
    public void clearContent() {
        this.player.getInventory().getNonEquipmentItems().clear();
        this.player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
        this.player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        this.player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
        this.player.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
        this.player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        this.player.detectEquipmentUpdates();
        this.setChanged();
    }

    // CraftBukkit / Paper Container methods

    @Override
    public List<ItemStack> getContents() {
        List<ItemStack> contents = new ArrayList<>(CONTAINER_SIZE);
        for (int i = 0; i < CONTAINER_SIZE; i++) {
            contents.add(this.getItem(i));
        }
        return contents;
    }

    @Override
    public void onOpen(CraftHumanEntity player) {
        this.viewers.add(player);
    }

    @Override
    public void onClose(CraftHumanEntity player) {
        this.viewers.remove(player);
    }

    @Override
    public List<HumanEntity> getViewers() {
        return this.viewers;
    }

    @Override
    public int getMaxStackSize() {
        return this.maxStack;
    }

    @Override
    public void setMaxStackSize(int size) {
        this.maxStack = size;
    }

    @Override
    public @Nullable InventoryHolder getOwner() {
        return this.player.getBukkitEntity();
    }

    @Override
    public @Nullable Location getLocation() {
        return this.player.getBukkitEntity().getLocation();
    }
}
