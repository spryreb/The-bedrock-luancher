#pragma once

#include "../Module.hpp"

#include <chrono>
#include <mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

// Replay Recorder: a real in-game recorder for BedrockTools.
//
// Turn the module ON to start recording and OFF to save. It records, about 10 times a second:
//   - every player's position and the direction they are looking (yaw / pitch)
//   - nearby mobs and items as "mob_N" tracks
//   - the blocks around you (the visible surface, re-scanned every 10 seconds)
// The file goes to /sdcard/games/BedrockTools/replays/<time>.json. Import it in the Spry CLIENT BE
// launcher (Files tab -> Replays -> Import replay), edit it there, or export it to Blender.
class ReplayRecorderModule : public Module {
public:
    ReplayRecorderModule();
    ~ReplayRecorderModule() override;

    void onInit() override;
    void onEnable() override;
    void onDisable() override;
    void loadConfig(const nlohmann::json& j) override;
    void saveConfig(nlohmann::json& j) override;

    void onLocalPlayerTick(void* localPlayer);

    // One sample every N game ticks (20 ticks = 1 second). 2 = 10 samples per second.
    int sampleTicks = 2;
    // Stop adding samples after this many minutes (0 = no limit).
    int maxMinutes = 30;
    // Record nearby mobs and items too.
    bool recordMobs = true;
    // Record the blocks around the player.
    bool recordBlocks = true;
    // How far from the player (in blocks) the block scan reaches.
    int blockRadius = 12;

private:
    struct Sample {
        double t;
        float x;
        float y;
        float z;
        float yaw;
        float pitch;
    };

    struct BlockRecord {
        int x;
        int y;
        int z;
        int type;
    };

    void startRecording();
    void stopAndSave();
    void scanBlocks(void* player);

    std::mutex mMutex;
    std::unordered_map<std::string, std::vector<Sample>> mTracks;
    std::vector<BlockRecord> mBlocks;
    std::unordered_set<long long> mSeenBlocks;
    std::unordered_map<void*, int> mBlockTypes;
    std::unordered_map<void*, int> mMobIds;
    int mNextMobId = 1;
    double mLastBlockScanMs = -1e9;
    std::chrono::steady_clock::time_point mStart{};
    bool mRecording = false;
    int mTickCounter = 0;

    static ReplayRecorderModule* s_instance;
};
