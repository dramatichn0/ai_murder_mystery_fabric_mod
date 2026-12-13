package ru.detective;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ToolMaterial;

/** Предметы детективного раунда и отдельная вкладка Creative. */
public final class DetectiveItems {
    private DetectiveItems() { }

    private static ResourceKey<Item> key(String name) {
        return ResourceKey.create(Registries.ITEM, DetectiveMod.id(name));
    }

    public static final Item KITCHEN_KNIFE = Registry.register(
            BuiltInRegistries.ITEM,
            key("kitchen_knife"),
            // В MC 26.1.2 нет SwordItem: меч собирается через Properties.sword(...).
            new Item(new Item.Properties().setId(key("kitchen_knife"))
                    .sword(ToolMaterial.STONE, 4.0F, 1.6F)
                    .stacksTo(1)));

    /** Отдельная вкладка только для ножа. */
    public static final CreativeModeTab DETECTIVE_TAB = Registry.register(
            BuiltInRegistries.CREATIVE_MODE_TAB,
            ResourceKey.create(Registries.CREATIVE_MODE_TAB, DetectiveMod.id("detective")),
            CreativeModeTab.builder(CreativeModeTab.Row.TOP, 0)
                    .title(Component.translatable("itemGroup.detective.detective"))
                    .icon(() -> new ItemStack(KITCHEN_KNIFE))
                    .displayItems((params, output) -> output.accept(KITCHEN_KNIFE))
                    .build());

    public static void register() {
        DetectiveMod.LOGGER.info("Зарегистрирован предмет kitchen_knife: {}", BuiltInRegistries.ITEM.getKey(KITCHEN_KNIFE));
    }
}
