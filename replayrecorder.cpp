#include "replayrecorder.hpp"

#include <bedrocktools/events/EventBus.hpp>
#include <bedrocktools/memory/Signatures.hpp>
#include <bedrocktools/sdk/world/Actor.hpp>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <ctime>
#include <filesystem>
#include <fstream>

namespace {

using RuntimeActorList_t = std::vector<void*> (*)(const bedrocktools::sdk::Level*);
using ActorIsPlayer_t    = bool (*)(void*);
using ActorNameTag_t     = std::string (*)(void*);
using BlockSourceGetBlock_t = void* (*)(void*, const bedrocktools::sdk::BlockPos&);

RuntimeActorList_t    s_actorList = nullptr;
ActorIsPlayer_t       s_isPlayer  = nullptr;
ActorNameTag_t        s_nameTag   = nullptr;
BlockSourceGetBlock_t s_getBlock  = nullptr;

constexpr size_t kMaxBlocks = 150000;
constexpr int kMaxMobsPerSample = 48;
constexpr float kMobRange = 64.0f;

// Removes Minecraft colour codes (a section sign followed by one character) and trims spaces.
std::string cleanName(const std::string& in) {
    std::string out;
    for (size_t i = 0; i < in.size(); ++i) {
        if (static_cast<unsigned char>(in[i]) == 0xC2 && i + 2 < in.size() &&
            static_cast<unsigned char>(in[i + 1]) == 0xA7) {
            i += 2; // skip the two bytes of the section sign, then the code character
            continue;
        }
        out += in[i];
    }
    const auto first = out.find_first_not_of(" \t\r\n");
    if (first == std::string::npos) return {};
    const auto last = out.find_last_not_of(" \t\r\n");
    return out.substr(first, last - first + 1);
}

std::string playerName(void* actor) {
    if (!actor) return {};
    if (s_nameTag) {
        auto name = cleanName(s_nameTag(actor));
        if (!name.empty()) return name;
    }
    const auto& fallback = static_cast<bedrocktools::sdk::Player*>(actor)->name();
    if (!fallback.empty() && fallback.size() <= 256) return cleanName(fallback);
    return {};
}

long long blockKey(int x, int y, int z) {
    return (static_cast<long long>(x & 0x1FFFFF) << 42) | (static_cast<long long>(y & 0x1FFFFF) << 21) |
           static_cast<long long>(z & 0x1FFFFF);
}

bool finite3(float x, float y, float z) { return std::isfinite(x) && std::isfinite(y) && std::isfinite(z); }

} // namespace

ReplayRecorderModule* ReplayRecorderModule::s_instance = nullptr;

ReplayRecorderModule::ReplayRecorderModule()
    : Module("Replay Recorder",
             "Turn on to start recording players, mobs and blocks. Turn off to save to /sdcard/games/BedrockTools/replays.") {
    showInMenu = true;
    s_instance = this;
}

ReplayRecorderModule::~ReplayRecorderModule() {
    if (s_instance == this) s_instance = nullptr;
}

void ReplayRecorderModule::onInit() {
    using bedrocktools::memory::resolve;
    using bedrocktools::memory::SignatureId;
    s_actorList = reinterpret_cast<RuntimeActorList_t>(resolve(SignatureId::LevelGetRuntimeActorList));
    s_isPlayer  = reinterpret_cast<ActorIsPlayer_t>(resolve(SignatureId::ActorIsPlayer));
    s_nameTag   = reinterpret_cast<ActorNameTag_t>(resolve(SignatureId::ActorGetNameTag));
    s_getBlock  = reinterpret_cast<BlockSourceGetBlock_t>(resolve(SignatureId::BlockSourceGetBlock));

    bedrocktools::events::bus().subscribe<bedrocktools::events::LocalPlayerTickEvent>([](auto& event) {
        if (s_instance && s_instance->enabled) s_instance->onLocalPlayerTick(event.player);
    });
}

void ReplayRecorderModule::onEnable() { startRecording(); }

void ReplayRecorderModule::onDisable() { stopAndSave(); }

void ReplayRecorderModule::startRecording() {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks.clear();
    mBlocks.clear();
    mSeenBlocks.clear();
    mBlockTypes.clear();
    mMobIds.clear();
    mNextMobId = 1;
    mLastBlockScanMs = -1e9;
    mStart = std::chrono::steady_clock::now();
    mTickCounter = 0;
    mRecording = true;
}

// Records the visible surface of the blocks around the player. Block names are not available here,
// so each different kind of block gets its own id ("block_0", "block_1", ...).
void ReplayRecorderModule::scanBlocks(void* playerPtr) {
    if (!recordBlocks || !s_getBlock || !playerPtr) return;
    auto* player = static_cast<bedrocktools::sdk::Actor*>(static_cast<bedrocktools::sdk::Player*>(playerPtr));
    auto* dimension = player->dimension();
    auto* region = dimension ? dimension->blockSource() : nullptr;
    if (!region) return;

    const auto pos = player->position();
    if (!finite3(pos.x, pos.y, pos.z)) return;
    const int cx = static_cast<int>(std::floor(pos.x));
    const int cy = static_cast<int>(std::floor(pos.y));
    const int cz = static_cast<int>(std::floor(pos.z));
    const int r = std::clamp(blockRadius, 4, 32);

    // A position far outside the world always answers with the "air" block.
    void* air = s_getBlock(region, bedrocktools::sdk::BlockPos{0, 32767, 0});
    if (!air) return;

    auto isAir = [&](int x, int y, int z) { return s_getBlock(region, bedrocktools::sdk::BlockPos{x, y, z}) == air; };

    for (int x = cx - r; x <= cx + r; ++x) {
        for (int z = cz - r; z <= cz + r; ++z) {
            for (int y = cy - 8; y <= cy + 8; ++y) {
                void* block = s_getBlock(region, bedrocktools::sdk::BlockPos{x, y, z});
                if (!block || block == air) continue;
                // keep only blocks that touch air: the visible shell
                if (!(isAir(x + 1, y, z) || isAir(x - 1, y, z) || isAir(x, y + 1, z) ||
                      isAir(x, y - 1, z) || isAir(x, y, z + 1) || isAir(x, y, z - 1))) continue;
                if (!mSeenBlocks.insert(blockKey(x, y, z)).second) continue;
                if (mBlocks.size() >= kMaxBlocks) return;

                auto it = mBlockTypes.find(block);
                if (it == mBlockTypes.end()) {
                    it = mBlockTypes.emplace(block, static_cast<int>(mBlockTypes.size())).first;
                }
                mBlocks.push_back(BlockRecord{x, y, z, it->second});
            }
        }
    }
}

void ReplayRecorderModule::onLocalPlayerTick(void* localPlayer) {
    if (!mRecording || !localPlayer) return;
    if (++mTickCounter < std::max(1, sampleTicks)) return;
    mTickCounter = 0;

    const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - mStart).count();
    if (maxMinutes > 0 && ms > maxMinutes * 60000.0) return; // limit reached: keep what we have

    auto* local = static_cast<bedrocktools::sdk::Actor*>(static_cast<bedrocktools::sdk::Player*>(localPlayer));
    const auto localPos = local->position();
    if (!finite3(localPos.x, localPos.y, localPos.z)) return;

    const auto* level = local->level();
    std::vector<void*> actors;
    if (level && s_actorList) actors = s_actorList(level);

    std::lock_guard<std::mutex> lock(mMutex);

    auto sample = [&](const std::string& name, bedrocktools::sdk::Actor* actor) {
        const auto p = actor->position();
        const auto rot = actor->rotation();
        if (!finite3(p.x, p.y, p.z)) return;
        const float yaw = std::isfinite(rot.y) ? rot.y : 0.0f;   // rotation.x = pitch, rotation.y = yaw
        const float pitch = std::isfinite(rot.x) ? rot.x : 0.0f;
        mTracks[name].push_back(Sample{ms, p.x, p.y, p.z, yaw, pitch});
    };

    std::unordered_set<void*> seen;
    seen.reserve(actors.size() + 1);
    seen.insert(localPlayer);
    if (const std::string name = playerName(localPlayer); !name.empty()) sample(name, local);

    int mobs = 0;
    for (void* raw : actors) {
        if (!raw || !seen.insert(raw).second) continue;
        auto* actor = static_cast<bedrocktools::sdk::Actor*>(raw);
        if (s_isPlayer && s_isPlayer(raw)) {
            const std::string name = playerName(raw);
            if (!name.empty()) sample(name, actor);
        } else if (recordMobs && mobs < kMaxMobsPerSample) {
            const auto p = actor->position();
            if (!finite3(p.x, p.y, p.z)) continue;
            const float dx = p.x - localPos.x;
            const float dz = p.z - localPos.z;
            if (dx * dx + dz * dz > kMobRange * kMobRange) continue;
            auto it = mMobIds.find(raw);
            if (it == mMobIds.end()) it = mMobIds.emplace(raw, mNextMobId++).first;
            sample("mob_" + std::to_string(it->second), actor);
            ++mobs;
        }
    }

    if (recordBlocks && ms - mLastBlockScanMs > 10000.0) {
        mLastBlockScanMs = ms;
        scanBlocks(localPlayer);
    }
}

void ReplayRecorderModule::stopAndSave() {
    if (!mRecording) return;

    std::unordered_map<std::string, std::vector<Sample>> tracks;
    std::vector<BlockRecord> blocks;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        mRecording = false;
        tracks.swap(mTracks);
        blocks.swap(mBlocks);
    }
    if (tracks.empty() && blocks.empty()) return;

    const auto nowSys = std::chrono::system_clock::now();
    const long long epochMs =
        std::chrono::duration_cast<std::chrono::milliseconds>(nowSys.time_since_epoch()).count();
    const double durationMs =
        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - mStart).count();

    std::time_t tt = std::chrono::system_clock::to_time_t(nowSys);
    std::tm tmLocal{};
    localtime_r(&tt, &tmLocal);
    char label[64];
    std::strftime(label, sizeof(label), "%b %d %H:%M", &tmLocal);

    // Same layout the Spry CLIENT BE launcher uses for its own replays.
    nlohmann::json j;
    j["id"] = std::to_string(epochMs);
    j["name"] = std::string("Replay ") + label;
    j["createdAt"] = epochMs;
    j["durationMs"] = static_cast<long long>(durationMs);
    j["hasCamera"] = false;

    nlohmann::json trackArray = nlohmann::json::array();
    for (const auto& entry : tracks) {
        nlohmann::json track;
        track["player"] = entry.first;
        nlohmann::json points = nlohmann::json::array();
        for (const auto& s : entry.second) {
            nlohmann::json point = nlohmann::json::array();
            point.push_back(std::round(s.t));
            point.push_back(s.x);
            point.push_back(s.y);
            point.push_back(s.z);
            point.push_back(s.yaw);
            point.push_back(s.pitch);
            points.push_back(point);
        }
        track["points"] = points;
        track["inventory"] = nlohmann::json::array();
        trackArray.push_back(track);
    }
    j["tracks"] = trackArray;

    nlohmann::json blockArray = nlohmann::json::array();
    for (const auto& b : blocks) {
        nlohmann::json block = nlohmann::json::array();
        block.push_back(b.x);
        block.push_back(b.y);
        block.push_back(b.z);
        block.push_back(std::string("block_") + std::to_string(b.type));
        blockArray.push_back(block);
    }
    j["blocks"] = blockArray;

    j["keyframes"] = nlohmann::json::array();
    j["resourcePacks"] = nlohmann::json::array();
    j["voice"] = nlohmann::json::array();
    j["source"] = "recorded";

    std::error_code ec;
    const std::filesystem::path dir = "/sdcard/games/BedrockTools/replays";
    std::filesystem::create_directories(dir, ec);
    std::ofstream out(dir / (std::to_string(epochMs) + ".json"), std::ios::binary);
    if (out) out << j.dump();
}

void ReplayRecorderModule::loadConfig(const nlohmann::json& j) {
    Module::loadConfig(j);
    sampleTicks = std::max(1, j.value("sampleTicks", sampleTicks));
    maxMinutes = std::max(0, j.value("maxMinutes", maxMinutes));
    recordMobs = j.value("recordMobs", recordMobs);
    recordBlocks = j.value("recordBlocks", recordBlocks);
    blockRadius = std::clamp(j.value("blockRadius", blockRadius), 4, 32);
}

void ReplayRecorderModule::saveConfig(nlohmann::json& j) {
    Module::saveConfig(j);
    j["sampleTicks"] = sampleTicks;
    j["maxMinutes"] = maxMinutes;
    j["recordMobs"] = recordMobs;
    j["recordBlocks"] = recordBlocks;
    j["blockRadius"] = blockRadius;
}
