package sosgsgmp.session;

import sosgsgmp.campaign.Campaign;

/**
 * The game save a co-op lobby starts from (spec §5 Co-op), on the host only: the save file's bytes, which every PC gets
 * at the start and loads, and the co-op campaign it continues; or no campaign for a game save of its own (a single
 * player one, say), which starts a new co-op campaign.
 */
public final class CoopSave {

    private final byte[] save;
    private final Campaign campaign;

    /** {@code campaign}: the co-op campaign {@code save} is a save of, or null. */
    public CoopSave(byte[] save, Campaign campaign) {
        if (save == null || save.length == 0)
            throw new IllegalArgumentException("SOSGSGMP: co-op from an empty save");
        if (campaign != null && !campaign.coop())
            throw new IllegalArgumentException("SOSGSGMP: co-op from a save of " + campaign.name() + ", which isn't co-op");
        this.save = save.clone();
        this.campaign = campaign;
    }

    /** The save file's bytes. */
    public byte[] save() {
        return save.clone();
    }

    /** The co-op campaign the save continues, or null for a new campaign. */
    public Campaign campaign() {
        return campaign;
    }
}
