package dev.inkboard.mealplan.persistence;

import dev.inkboard.mealplan.domain.LocalizedName;
import dev.inkboard.mealplan.domain.MealSlot;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One row of {@code mealplan_slot}. */
@Entity
@Table(name = "mealplan_slot")
public class MealSlotEntity {

    @Id
    @Column(name = "id", length = 32)
    private String id;

    @Column(name = "name_de", nullable = false, length = 80)
    private String nameDe;

    @Column(name = "name_en", nullable = false, length = 80)
    private String nameEn;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "active", nullable = false)
    private boolean active;

    protected MealSlotEntity() {
    }

    public MealSlotEntity(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    /** Copies name, sort order and active flag of the domain slot (the id never changes). */
    public void apply(MealSlot slot) {
        this.nameDe = slot.name().de();
        this.nameEn = slot.name().en();
        this.sortOrder = slot.sortOrder();
        this.active = slot.active();
    }

    public MealSlot toSlot() {
        return new MealSlot(id, LocalizedName.of(nameDe, nameEn), sortOrder, active);
    }
}
