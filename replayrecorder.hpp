#pragma once

#include "../Module.hpp"

#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include <chrono>

// Records where every player moves. Turn the module ON to start recording and OFF to save.
// The recording is written to /sdcard/games/BedrockTools/replays/<time>.json, which the
// Spry CLIENT BE launcher can import (Files tab -> Replays -> Import replay).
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

    // Take one sample every N game ticks (20 ticks = 1 second). 2 = 10 samples per second.
    int sampleTicks = 2;
    // Stop adding samples after this many minutes (0 = no limit).
    int maxMinutes = 30;

private:
    struct Sample {
        double t;
        float x;
        float y;
        float z;
    };

    void startRecording();
    void stopAndSave();

    std::mutex mMutex;
    std::unordered_map<std::string, std::vector<Sample>> mTracks;
    std::chrono::steady_clock::time_point mStart{};
    bool mRecording = false;
    int mTickCounter = 0;

    static ReplayRecorderModule* s_instance;
};
