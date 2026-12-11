// Block layers adapted from the workspace gemini-code arena plans.
final class ArenaPlans {
    static final String[][] DIG = {
        {"SSSSSS", "SmmmmS", "SuuuSS", "SmmmSS", "SSSSSS", "SSSSSS"},
        {"f....f", "......", "......", "......", ".....C", "......"},
        {"f....f", "......", "......", "......", "......", "......"},
        {"WWWWWW", "oooooo", "WWWWWW", "......", "......", "......"},
    };

    static final String[][] STABLE = {
        {"cSSSSSc", "SmmmmmS", "SmmwmmS", "SmmmmmS", "SmmmmmS", "cSSSSSc"},
        {"f.f.f.f", "f..H..f", ".......", ".......", "f.....f", "f.f.f.f"},
        {"f.....f", "f.....f", ".......", ".......", "f.....f", "f.....f"},
        {"ppppppp", "ooooooo", "WWWWWWW", "ooooooo", "ppppppp", "......."},
    };

    static final String[][] OASIS = {
        {"SSSSSSSSSSS", "SmmmmmmmmmS", "SmmwwwwwmmS", "SmmwwwwwmmS", "SmmwwwwwmmS", "SmmwwwwwmmS", "SmmmmmmmmmS", "SmmmmmmmmmS", "SSSSSSSSSSS", "SSSSSSSSSSS", "SSSSSSSSSSS"},
        {".........b.", ".J.........", "...........", "...........", "...........", "...........", ".........b.", ".f...f...f.", ".fC..u..Cf.", ".f...f...f.", "..........."},
        {".........b.", ".J.........", "...........", "...........", "...........", "...........", "...........", ".f.......f.", "...........", ".f.......f.", "..........."},
        {".lll.......", ".lJl.......", ".lll.......", "...........", "...........", "...........", "...........", ".ooooooooo.", ".WWWWWWWWW.", ".ooooooooo.", "..........."},
        {"..l........", ".lll.......", "..l........", "...........", "...........", "...........", "...........", "...........", "...........", "...........", "..........."},
    };

    static final String[][] MINE = {
        {"rrrrrrrrr", "rymmmmmyr", "rmmmmmmmr", "rmmmmmmmr", "rmmmmmmmr", "rmmmmmmmr", "rmmmmmmmr", "cSSSSSSSc", "cSSSSSSSc"},
        {"rymmummyr", "rJ.....Jr", "rV..C..Vr", "rJ.....Jr", "r.......r", "rJ.....Jr", "r.......r", "f.......f", "........."},
        {"rymmmmmyr", "rJ.....Jr", "r.......r", "rJ.....Jr", "r.......r", "rJ.....Jr", "r.......r", "f.......f", "........."},
        {"rrrrrrrrr", "rJJJJJJJr", "rmmmmmmmr", "rJJJJJJJr", "rmmmmmmmr", "rJJJJJJJr", "rmmmmmmmr", "ppppppppp", "........."},
        {"..rrrrr..", ".rrrrrrr.", ".rrrrrrr.", "..rrrrr..", ".........", ".........", ".........", ".........", "........."},
    };

    static final String[][] FORT = {
        {"ccccccccc", "cmmmmmmmc", "cmmmmmmmc", "cmmmmmmmc", "cmmmmmmmc", "cmmmmmmmc", "cmmmmmmmc", "cmmmmmmmc", "ccc+++ccc"},
        {"cmmmgmmmc", "mB..u..Cm", "m.......m", "m.......m", "m.......m", "m......am", "mT..u..Cm", "cmm...mmc", "........."},
        {"cmmmgmmmc", "m.......m", "m.......m", "m.......m", "m.......m", "m......am", "m.......m", "cmm...mmc", "........."},
        {"ttttgtttt", "tPPPPPPPt", "tPP...PPt", "tPP...PPt", "tPP...PPt", "tPP...Pat", "tPPPPPPPt", "ttttttttt", "........."},
        {"x.x.g.x.x", ".........", ".........", ".........", ".........", ".........", ".........", "x.x...x.x", "........."},
    };

    static final String[][] OBELISK = {
        {"..ccccc..", ".cmmmmmc.", "cmmmmmmmc", "cmmzhzmmc", "cmmhNhmmc", "cmmzhzmmc", "cmmmmmmmc", ".cmmmmmc.", "..ccccc.."},
        {".........", "..Q...Q..", "...C.u...", ".Q.....Q.", "....N....", ".Q.....Q.", "...u.C...", "..Q...Q..", "........."},
        {".........", "..Q...Q..", ".........", ".Q.....Q.", "....h....", ".Q.....Q.", ".........", "..Q...Q..", "........."},
        {".........", ".ppppppp.", ".p.....p.", ".p..h..p.", ".p.hNh.p.", ".p..h..p.", ".p.....p.", ".ppppppp.", "........."},
        {".........", ".........", ".........", "....h....", "...hEh...", "....h....", ".........", ".........", "........."},
        {".........", ".........", ".........", ".........", "....Q....", ".........", ".........", ".........", "........."},
        {".........", ".........", ".........", ".........", "....N....", ".........", ".........", ".........", "........."},
        {".........", ".........", ".........", ".........", "....E....", ".........", ".........", ".........", "........."},
    };

    private ArenaPlans() {}
}
