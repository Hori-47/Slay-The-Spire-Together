package io.spirecoop.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Complete deterministic catalog of vanilla Slay the Spire 1 draftable cards, relics,
 * potions, and events. Every ID matches the exact CardLibrary / RelicLibrary / PotionHelper
 * constant verified against desktop-1.0.jar. Pure Java (no game runtime dependency).
 */
public final class VanillaContentCatalog {
    private VanillaContentCatalog() { }

    public static final List<String> IRONCLAD_CARDS = Collections.unmodifiableList(Arrays.asList(
            "Anger", "Armaments", "Barricade", "Battle Trance", "Berserk", "Blood for Blood",
            "Bloodletting", "Bludgeon", "Body Slam", "Brutality", "Burning Pact", "Carnage",
            "Clash", "Cleave", "Clothesline", "Combust", "Corruption", "Dark Embrace",
            "Demon Form", "Disarm", "Double Tap", "Dropkick", "Dual Wield", "Entrench",
            "Evolve", "Exhume", "Feed", "Feel No Pain", "Fiend Fire", "Fire Breathing",
            "Flame Barrier", "Flex", "Ghostly Armor", "Havoc", "Headbutt", "Heavy Blade",
            "Hemokinesis", "Immolate", "Impervious", "Infernal Blade", "Inflame", "Intimidate",
            "Iron Wave", "Juggernaut", "Limit Break", "Metallicize", "Offering", "Perfected Strike",
            "Pommel Strike", "Power Through", "Pummel", "Rage", "Rampage", "Reaper",
            "Reckless Charge", "Rupture", "Searing Blow", "Second Wind", "Seeing Red", "Sentinel",
            "Sever Soul", "Shockwave", "Shrug It Off", "Spot Weakness", "Sword Boomerang",
            "Thunderclap", "True Grit", "Twin Strike", "Uppercut", "Warcry", "Whirlwind", "Wild Strike"
    ));

    public static final List<String> SILENT_CARDS = Collections.unmodifiableList(Arrays.asList(
            "A Thousand Cuts", "Accuracy", "Acrobatics", "Adrenaline", "After Image", "All Out Attack",
            "Backflip", "Backstab", "Bane", "Blade Dance", "Blur", "Bouncing Flask",
            "Bullet Time", "Burst", "Calculated Gamble", "Caltrops", "Catalyst", "Choke",
            "Cloak And Dagger", "Concentrate", "Corpse Explosion", "Crippling Poison", "Dagger Spray",
            "Dagger Throw", "Dash", "Deadly Poison", "Deflect", "Die Die Die", "Distraction",
            "Dodge and Roll", "Doppelganger", "Endless Agony", "Envenom", "Escape Plan", "Eviscerate",
            "Expertise", "Finisher", "Flechettes", "Flying Knee", "Footwork", "Glass Knife",
            "Grand Finale", "Heel Hook", "Infinite Blades", "Leg Sweep", "Malaise", "Masterful Stab",
            "Night Terror", "Noxious Fumes", "Outmaneuver", "Phantasmal Killer", "PiercingWail",
            "Poisoned Stab", "Predator", "Prepared", "Quick Slash", "Reflex", "Riddle With Holes",
            "Setup", "Skewer", "Slice", "Storm of Steel", "Sucker Punch", "Tactician",
            "Terror", "Tools of the Trade", "Underhanded Strike", "Unload", "Venomology",
            "Well Laid Plans", "Wraith Form v2"
    ));

    public static final List<String> DEFECT_CARDS = Collections.unmodifiableList(Arrays.asList(
            "Aggregate", "All For One", "Amplify", "Auto Shields", "Ball Lightning", "Barrage",
            "Beam Cell", "Biased Cognition", "Blizzard", "BootSequence", "Buffer", "Capacitor",
            "Chaos", "Chill", "Cold Snap", "Compile Driver", "Conserve Battery", "Consume",
            "Coolheaded", "Core Surge", "Creative AI", "Darkness", "Defragment", "Doom and Gloom",
            "Double Energy", "Echo Form", "Electrodynamics", "FTL", "Fission", "Force Field",
            "Fusion", "Gash", "Genetic Algorithm", "Glacier", "Go for the Eyes", "Heatsinks",
            "Hello World", "Hologram", "Hyperbeam", "Leap", "Lockon", "Loop",
            "Machine Learning", "Melter", "Meteor Strike", "Multi-Cast", "Rainbow", "Reboot",
            "Rebound", "Recycle", "Redo", "Reinforced Body", "Reprogram", "Rip and Tear",
            "Scrape", "Seek", "Self Repair", "Skim", "Stack", "Static Discharge", "Steam",
            "Steam Power", "Storm", "Streamline", "Sunder", "Sweeping Beam", "Tempest",
            "Thunder Strike", "Turbo", "Undo", "White Noise"
    ));

    public static final List<String> WATCHER_CARDS = Collections.unmodifiableList(Arrays.asList(
            "Adaptation", "Alpha", "BattleHymn", "Blasphemy", "BowlingBash", "Brilliance",
            "CarveReality", "ClearTheMind", "Collect", "Conclude", "ConjureBlade", "Consecrate",
            "Crescendo", "CrushJoints", "CutThroughFate", "DeceiveReality", "DeusExMachina",
            "DevaForm", "Devotion", "EmptyBody", "EmptyFist", "EmptyMind", "Establishment",
            "Evaluate", "Fasting2", "FearNoEvil", "FlurryOfBlows", "FlyingSleeves", "FollowUp",
            "ForeignInfluence", "Halt", "Indignation", "InnerPeace", "Judgement", "JustLucky",
            "LessonLearned", "LikeWater", "MasterReality", "Meditate", "MentalFortress", "Nirvana",
            "Omniscience", "PathToVictory", "Perseverance", "Pray", "Prostrate", "Protect",
            "Ragnarok", "ReachHeaven", "Sanctity", "SandsOfTime", "SashWhip", "Scrawl",
            "SignatureMove", "SpiritShield", "Study", "Swivel", "TalkToTheHand", "Tantrum",
            "ThirdEye", "Vault", "Vengeance", "Wallop", "WaveOfTheHand", "Weave",
            "WheelKick", "WindmillStrike", "Wireheading", "Wish", "Worship", "WreathOfFlame"
    ));

    public static final List<String> COLORLESS_CARDS = Collections.unmodifiableList(Arrays.asList(
            "Apotheosis", "Bandage Up", "Blind", "Chrysalis", "Dark Shackles", "Deep Breath",
            "Discovery", "Dramatic Entrance", "Enlightenment", "Finesse", "Flash of Steel",
            "Forethought", "Good Instincts", "HandOfGreed", "Impatience", "Jack Of All Trades",
            "Madness", "Magnetism", "Master of Strategy", "Mayhem", "Metamorphosis", "Mind Blast",
            "Panacea", "Panache", "PanicButton", "Purity", "Sadistic Nature", "Secret Technique",
            "Secret Weapon", "Swift Strike", "The Bomb", "Thinking Ahead", "Transmutation",
            "Trip", "Violence"
    ));

    public static final List<String> SHARED_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Akabeko", "Anchor", "Ancient Tea Set", "Art of War", "Bag of Marbles", "Bag of Preparation",
            "Bird Faced Urn", "Blood Vial", "Bronze Scales", "Calipers", "CaptainsWheel",
            "Centennial Puzzle", "Chemical X", "ClockworkSouvenir", "Dead Branch", "Eternal Feather",
            "FossilizedHelix", "Frozen Egg 2", "Gambling Chip", "Ginger", "Golden Idol", "Gremlin Horn", "HandDrill",
            "Happy Flower", "HornCleat", "Ice Cream", "Incense Burner", "InkBottle", "Kunai",
            "Lantern", "Lee's Waffle", "Letter Opener", "Lizard Tail", "Mango", "MealTicket",
            "Meat on the Bone", "Medical Kit", "Membership Card", "Mercury Hourglass", "Molten Egg 2", "Mummified Hand",
            "MutagenicStrength", "Nunchaku", "Oddly Smooth Stone", "Old Coin", "OrangePellets",
            "Orichalcum", "Ornamental Fan", "Pantograph", "Peace Pipe", "Pear", "Pen Nib",
            "Pocketwatch", "Potion Belt", "Question Card", "Regal Pillow", "Shovel", "Shuriken",
            "Singing Bowl", "Sling", "Smiling Mask", "StoneCalendar", "Strawberry", "StrikeDummy",
            "Sundial", "TheAbacus", "Thread and Needle", "Toolbox", "Torii", "Toxic Egg 2", "Toy Ornithopter",
            "TungstenRod", "Turnip", "Unceasing Top", "Vajra"
    ));

    public static final List<String> IRONCLAD_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Champion Belt", "Charon's Ashes", "Magic Flower", "Paper Frog", "Red Skull", "Self Forming Clay"
    ));

    public static final List<String> SILENT_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Ninja Scroll", "Paper Crane", "Snake Skull", "Tingsha", "Tough Bandages", "TwistedFunnel"
    ));

    public static final List<String> DEFECT_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Cables", "DataDisk", "Emotion Chip", "Runic Capacitor", "Symbiotic Virus"
    ));

    public static final List<String> WATCHER_RELICS = Collections.unmodifiableList(Arrays.asList(
            "CloakClasp", "Damaru", "GoldenEye", "TeardropLocket", "VioletLotus"
    ));

    public static final List<String> BOSS_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Astrolabe", "Black Star", "Busted Crown", "Calling Bell", "Coffee Dripper",
            "Cursed Key", "Ectoplasm", "Empty Cage", "Fusion Hammer", "Pandora's Box",
            "Philosopher's Stone", "Runic Dome", "Runic Pyramid", "SacredBark", "SlaversCollar",
            "Snecko Eye", "Sozu", "Tiny House", "Velvet Choker"
    ));

    public static final List<String> IRONCLAD_BOSS_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Black Blood", "Runic Cube"
    ));

    public static final List<String> SILENT_BOSS_RELICS = Collections.unmodifiableList(Arrays.asList(
            "Ring of the Serpent", "HoveringKite", "WristBlade"
    ));

    public static final List<String> DEFECT_BOSS_RELICS = Collections.unmodifiableList(Arrays.asList(
            "FrozenCore", "Nuclear Battery", "Inserter"
    ));

    public static final List<String> WATCHER_BOSS_RELICS = Collections.unmodifiableList(Arrays.asList(
            "HolyWater"
    ));

    public static final List<String> CURSE_CARDS = Collections.unmodifiableList(Arrays.asList(
            "Clumsy", "Decay", "Doubt", "Injury", "Normality", "Pain", "Parasite", "Regret", "Shame", "Writhe"
    ));

    public static final List<String> SPECIAL_EVENT_CARDS = Collections.unmodifiableList(Arrays.asList(
            "Ghostly", "Bite", "J.A.X.", "RitualDagger"
    ));

    private static final Set<String> POWER_CARD_SET = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "A Thousand Cuts", "Accuracy", "Adaptation", "After Image", "Barricade", "BattleHymn",
            "Berserk", "Biased Cognition", "Brutality", "Buffer", "Caltrops", "Capacitor",
            "Combust", "Corruption", "Creative AI", "Dark Embrace", "Defragment", "Demon Form",
            "DevaForm", "Devotion", "Discipline", "Echo Form", "Electrodynamics", "Envenom",
            "Establishment", "Evolve", "Fasting2", "Feel No Pain", "Fire Breathing", "Footwork",
            "Heatsinks", "Hello World", "Infinite Blades", "Inflame", "Juggernaut", "LikeWater",
            "Loop", "Machine Learning", "Magnetism", "MasterReality", "Mayhem", "MentalFortress",
            "Metallicize", "Nirvana", "Noxious Fumes", "Panache", "Rupture", "Sadistic Nature",
            "Self Repair", "Static Discharge", "Storm", "Study", "Tools of the Trade",
            "Well Laid Plans", "Wireheading", "Wraith Form v2"
    )));

    private static final Set<String> ATTACK_CARD_SET = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "All For One", "All Out Attack", "Anger", "Backstab", "Ball Lightning", "Bane",
            "Barrage", "Bash", "Beam Cell", "Bite", "Blizzard", "Blood for Blood",
            "Bludgeon", "Body Slam", "BowlingBash", "Brilliance", "Carnage", "CarveReality",
            "Choke", "Clash", "Cleave", "Clothesline", "Cold Snap", "Compile Driver",
            "Conclude", "Consecrate", "Core Surge", "CrushJoints", "CutThroughFate", "Dagger Spray",
            "Dagger Throw", "Dash", "Die Die Die", "Doom and Gloom", "Dramatic Entrance", "Dropkick",
            "EmptyFist", "Endless Agony", "Eruption", "Eviscerate", "FTL", "FearNoEvil",
            "Feed", "Fiend Fire", "Finisher", "Flash of Steel", "Flechettes", "FlurryOfBlows",
            "Flying Knee", "FlyingSleeves", "FollowUp", "Gash", "Glass Knife", "Go for the Eyes",
            "Grand Finale", "HandOfGreed", "Headbutt", "Heavy Blade", "Heel Hook", "Hemokinesis",
            "Hyperbeam", "Immolate", "Iron Wave", "JustLucky", "LessonLearned", "Lockon",
            "Masterful Stab", "Melter", "Meteor Strike", "Mind Blast", "Neutralize", "Perfected Strike",
            "Poisoned Stab", "Pommel Strike", "Predator", "Pummel", "Quick Slash", "Ragnarok",
            "Rampage", "ReachHeaven", "Reaper", "Rebound", "Reckless Charge", "Riddle With Holes",
            "Rip and Tear", "RitualDagger", "SandsOfTime", "SashWhip", "Scrape", "Searing Blow",
            "Sever Soul", "SignatureMove", "Skewer", "Slice", "Streamline", "Strike_B",
            "Strike_G", "Strike_P", "Strike_R", "Sucker Punch", "Sunder", "Sweeping Beam",
            "Swift Strike", "Sword Boomerang", "TalkToTheHand", "Tantrum", "Thunder Strike", "Thunderclap",
            "Twin Strike", "Underhanded Strike", "Unload", "Uppercut", "Wallop", "Weave",
            "WheelKick", "Whirlwind", "Wild Strike", "WindmillStrike"
    )));

    private static final Set<String> CURSE_CARD_SET = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "AscendersBane", "Clumsy", "CurseOfTheBell", "Decay", "Doubt", "Injury",
            "Normality", "Pain", "Parasite", "Regret", "Shame", "Writhe"
    )));

    public static final List<String> SHARED_POTIONS = Collections.unmodifiableList(Arrays.asList(
            "Ancient Potion", "AttackPotion", "BlessingOfTheForge", "Block Potion", "ColorlessPotion",
            "CultistPotion", "Dexterity Potion", "DistilledChaos", "DuplicationPotion", "Energy Potion",
            "EssenceOfSteel", "Explosive Potion", "FairyPotion", "FearPotion", "Fire Potion",
            "GamblersBrew", "LiquidBronze", "LiquidMemories", "PowerPotion", "Regen Potion",
            "SkillPotion", "SneckoOil", "SpeedPotion", "SteroidPotion", "Strength Potion",
            "Swift Potion", "Weak Potion"
    ));

    public static final List<String> IRONCLAD_POTIONS = Collections.unmodifiableList(Arrays.asList(
            "BloodPotion", "ElixirPotion", "HeartOfIron"
    ));

    public static final List<String> SILENT_POTIONS = Collections.unmodifiableList(Arrays.asList(
            "Poison Potion", "CunningPotion", "GhostInAJar"
    ));

    public static final List<String> DEFECT_POTIONS = Collections.unmodifiableList(Arrays.asList(
            "FocusPotion", "PotionOfCapacity", "EssenceOfDarkness"
    ));

    public static final List<String> WATCHER_POTIONS = Collections.unmodifiableList(Arrays.asList(
            "BottledMiracle", "StancePotion", "Ambrosia"
    ));

    public static final class VanillaEventDef {
        public final String id;
        public final int act; // 1=Exordium, 2=City, 3=Beyond, 0=Any Act Shrine
        public final String title;
        public final String opt0;
        public final String opt1;
        public final String opt2;

        VanillaEventDef(String id, int act, String title, String opt0, String opt1, String opt2) {
            this.id = id;
            this.act = act;
            this.title = title;
            this.opt0 = opt0;
            this.opt1 = opt1;
            this.opt2 = opt2;
        }
    }

    public static final List<VanillaEventDef> VANILLA_EVENTS = Collections.unmodifiableList(Arrays.asList(
            // Act 1 (Exordium)
            new VanillaEventDef("big-fish", 1, "Big Fish",
                    "Banana: Heal 33% HP", "Donut: Gain +5 Max HP", "Box: Gain a Relic (+Curse: Regret)"),
            new VanillaEventDef("world-of-goop", 1, "World of Goop",
                    "Gather Gold: Gain 75g, Lose 11 HP", "Leave It: Lose nothing", "Cleanse: Heal 6 HP"),
            new VanillaEventDef("shining-light", 1, "Shining Light",
                    "Enter Light: Upgrade 2 cards, Lose 20% HP", "Leave: Gain 25g", "Meditate: Heal 10 HP"),
            new VanillaEventDef("cleric", 1, "The Cleric",
                    "Heal: Pay 35g, Heal 25% HP", "Purify: Pay 50g, Remove a card", "Leave"),
            new VanillaEventDef("wing-statue", 1, "Wing Statue",
                    "Pray: Lose 7 HP, Remove a card", "Destroy: Gain 60g", "Leave"),
            new VanillaEventDef("golden-idol", 1, "Golden Idol",
                    "Take Idol: Lose 20% HP, Gain +100g & Golden Idol", "Smash: Lose 10% Max HP, Gain Golden Idol", "Leave Safely"),
            new VanillaEventDef("scrap-ooze", 1, "Scrap Ooze",
                    "Reach Inside: Lose 8 HP, Gain Relic", "Scrape Edges: Lose 3 HP, Gain 45g", "Leave"),
            new VanillaEventDef("living-wall", 1, "Living Wall",
                    "Forget: Remove a card", "Change: Transform a card", "Grow: Upgrade a card"),
            new VanillaEventDef("sssserpent", 1, "The Ssssserpent",
                    "Agree: Gain 175g (+Curse: Doubt)", "Disagree: Leave safely", "Barter: Gain 55g"),
            new VanillaEventDef("dead-adventurer", 1, "Dead Adventurer",
                    "Search Corpse: Lose 12 HP, Gain Relic & 30g", "Quick Loot: Gain 35g", "Leave"),
            new VanillaEventDef("mushrooms", 1, "Hypnotizing Colored Mushrooms",
                    "Stomp: Lose 14 HP, Gain Relic & 30g", "Eat: Heal 25% HP (+Curse: Parasite)", "Leave"),
            new VanillaEventDef("golden-wing", 1, "Golden Wing",
                    "Pray: Lose 7 HP, Remove a card", "Destroy: Gain 70g", "Leave"),
            // Act 2 (The City)
            new VanillaEventDef("ancient-writing", 2, "Ancient Writing",
                    "Elegance: Remove a card", "Simplicity: Upgrade all Strikes & Defends", "Leave"),
            new VanillaEventDef("cursed-tome", 2, "Cursed Tome",
                    "Read Deeply: Lose 16 HP, Gain Rare Relic", "Skim: Lose 5 HP, Gain 65g", "Stop Reading"),
            new VanillaEventDef("forgotten-altar", 2, "Forgotten Altar",
                    "Sacrifice: Lose 25% HP, Gain +5 Max HP & Relic", "Desecrate: Gain 90g (+Curse: Decay)", "Leave"),
            new VanillaEventDef("the-library", 2, "The Library",
                    "Read: Gain a random upgraded class card", "Sleep: Heal 33% HP", "Browse: Upgrade 1 card"),
            new VanillaEventDef("the-mausoleum", 2, "The Mausoleum",
                    "Open Coffin: Gain Relic (+Curse: Writhe)", "Leave Safely", "Pray: Heal 10 HP"),
            new VanillaEventDef("the-joust", 2, "The Joust",
                    "Bet on Owner (50g): Gain 250g", "Bet on Murderer (50g): Gain 100g", "Walk Away"),
            new VanillaEventDef("vampires", 2, "Vampires(?)",
                    "Accept: Lose 30% Max HP, Replace Strikes with 5 Bites", "Refuse: Leave safely", "Drink Gently: Heal 15 HP"),
            new VanillaEventDef("council-of-ghosts", 2, "Council of Ghosts",
                    "Accept: Lose 50% Max HP, Gain 3 Apparitions", "Refuse: Leave safely", "Listen: Gain 1 Apparition, Lose 10 HP"),
            new VanillaEventDef("masked-bandits", 2, "Masked Bandits",
                    "Fight Off: Lose 15 HP, Gain Relic & 50g", "Pay Toll: Lose all Gold", "Intimidate: Lose 6 HP, Keep Gold"),
            new VanillaEventDef("augmenter", 2, "Augmenter",
                    "Test J.A.X.: Gain J.A.X. card", "Become Test Subject: Transform 2 cards", "Ingest Mutagens: Gain MutagenicStrength"),
            new VanillaEventDef("old-beggar", 2, "Old Beggar",
                    "Offer 75g: Remove a card", "Offer 35g: Heal 20 HP", "Leave"),
            new VanillaEventDef("pleading-vagrant", 2, "Pleading Vagrant",
                    "Offer 85g: Gain Relic", "Rob: Gain Relic (+Curse: Shame)", "Leave"),
            // Act 3 (The Beyond)
            new VanillaEventDef("mind-bloom", 3, "Mind Bloom",
                    "I am Rich: Gain 250g (+Curse: Normality)", "I am Awake: Upgrade 3 cards, Lose 15 HP", "I am Healthy: Full Heal"),
            new VanillaEventDef("sensory-stone", 3, "Sensory Stone",
                    "Recall: Gain 1 Colorless Card", "Focus: Lose 5 HP, Gain 2 Colorless Cards", "Deep Memory: Lose 10 HP, Gain 3 Colorless Cards"),
            new VanillaEventDef("mysterious-sphere", 3, "Mysterious Sphere",
                    "Open Sphere: Lose 14 HP, Gain Relic & 50g", "Tap Gently: Heal 12 HP", "Leave"),
            new VanillaEventDef("falling", 3, "Falling",
                    "Land: Remove a Skill/Attack from deck", "Brace: Lose 12 HP, Keep deck", "Focus: Upgrade 1 card, Lose 10 HP"),
            new VanillaEventDef("winding-halls", 3, "Winding Halls",
                    "Embrace Madness: Lose 12% HP, Gain 2 Madness", "Focus: Heal 25% HP (+Curse: Writhe)", "Retrace Steps: Lose 5% Max HP"),
            new VanillaEventDef("moai-head", 3, "Moai Head",
                    "Jump Inside: Lose 18% Max HP, Full Heal", "Offer Golden Idol: Gain 333g", "Leave"),
            new VanillaEventDef("tomb-red-mask", 3, "Tomb of Lord Red Mask",
                    "Don the Mask: Pay all Gold, Gain Relic", "Claim Tribute: Gain 222g", "Leave"),
            new VanillaEventDef("the-nest", 3, "The Nest",
                    "Smash & Grab: Gain 99g", "Stay in Line: Lose 6 HP, Gain Ritual Dagger", "Leave"),
            // Shared Shrines (Any Act)
            new VanillaEventDef("bonfire-spirits", 0, "Bonfire Spirits",
                    "Offer a Card: Remove a card, Heal 25 HP & +5 Max HP", "Warm Hands: Heal 12 HP", "Leave"),
            new VanillaEventDef("duplicator", 0, "The Duplicator",
                    "Pray: Duplicate your strongest upgraded/first card", "Study: Upgrade 1 card", "Leave"),
            new VanillaEventDef("the-lab", 0, "The Lab",
                    "Search: Gain 2 random Potions", "Salvage: Gain 45g", "Leave"),
            new VanillaEventDef("designer-in-spire", 0, "Designer In-Spire",
                    "Adjustments (40g): Upgrade 1 card", "Clean Up (75g): Remove 1 card", "Punch: Lose 3 HP, Leave")
    ));

    public static String cardType(String cardId) {
        if (cardId == null) { return "SKILL"; }
        if (CURSE_CARD_SET.contains(cardId)) { return "CURSE"; }
        if (POWER_CARD_SET.contains(cardId)) { return "POWER"; }
        if (ATTACK_CARD_SET.contains(cardId)) { return "ATTACK"; }
        return "SKILL";
    }

    public static List<String> cardsForClassByType(String clazz, String cardType) {
        List<String> out = new ArrayList<String>();
        for (String id : cardsForClass(clazz)) {
            if (cardType.equals(cardType(id))) { out.add(id); }
        }
        return out;
    }

    public static List<VanillaEventDef> eventsForAct(int actNum) {
        List<VanillaEventDef> out = new ArrayList<VanillaEventDef>();
        for (VanillaEventDef ev : VANILLA_EVENTS) {
            if (ev.act == actNum || ev.act == 0) { out.add(ev); }
        }
        return out;
    }

    public static List<String> cardsForClass(String clazz) {
        if ("IRONCLAD".equals(clazz)) { return IRONCLAD_CARDS; }
        if ("THE_SILENT".equals(clazz)) { return SILENT_CARDS; }
        if ("DEFECT".equals(clazz)) { return DEFECT_CARDS; }
        return WATCHER_CARDS;
    }

    public static List<String> relicsForClass(String clazz) {
        List<String> all = new ArrayList<String>(SHARED_RELICS);
        if ("IRONCLAD".equals(clazz)) { all.addAll(IRONCLAD_RELICS); }
        else if ("THE_SILENT".equals(clazz)) { all.addAll(SILENT_RELICS); }
        else if ("DEFECT".equals(clazz)) { all.addAll(DEFECT_RELICS); }
        else if ("WATCHER".equals(clazz)) { all.addAll(WATCHER_RELICS); }
        return all;
    }

    public static List<String> bossRelicsForClass(String clazz) {
        List<String> all = new ArrayList<String>(BOSS_RELICS);
        if ("IRONCLAD".equals(clazz)) { all.addAll(IRONCLAD_BOSS_RELICS); }
        else if ("THE_SILENT".equals(clazz)) { all.addAll(SILENT_BOSS_RELICS); }
        else if ("DEFECT".equals(clazz)) { all.addAll(DEFECT_BOSS_RELICS); }
        else if ("WATCHER".equals(clazz)) { all.addAll(WATCHER_BOSS_RELICS); }
        return all;
    }

    public static List<String> potionsForClass(String clazz) {
        List<String> all = new ArrayList<String>(SHARED_POTIONS);
        if ("IRONCLAD".equals(clazz)) { all.addAll(IRONCLAD_POTIONS); }
        else if ("THE_SILENT".equals(clazz)) { all.addAll(SILENT_POTIONS); }
        else if ("DEFECT".equals(clazz)) { all.addAll(DEFECT_POTIONS); }
        else if ("WATCHER".equals(clazz)) { all.addAll(WATCHER_POTIONS); }
        return all;
    }

    public static boolean isPermanentEnergyBossRelic(String relicId) {
        return "Cursed Key".equals(relicId) || "Busted Crown".equals(relicId)
                || "Philosopher's Stone".equals(relicId) || "Coffee Dripper".equals(relicId)
                || "Fusion Hammer".equals(relicId) || "Velvet Choker".equals(relicId)
                || "Runic Dome".equals(relicId) || "Sozu".equals(relicId)
                || "Ectoplasm".equals(relicId) || "Mark of Pain".equals(relicId);
    }

    public static VanillaEventDef eventById(String id) {
        for (VanillaEventDef def : VANILLA_EVENTS) {
            if (def.id.equals(id)) { return def; }
        }
        return null;
    }
}
