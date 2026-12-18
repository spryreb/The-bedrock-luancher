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
#include <unordered_set>

namespace {

using RuntimeActorList_t = std::vector<void*> (*)(const bedrocktools::sdk::Level*);
using ActorIsPlayer_t    = bool (*)(void*);
using ActorNameTag_t     = std::string (*)(void*);

RuntimeActorList_t s_actorList = nullptr;
ActorIsPlayer_t    s_isPlayer  = nullptr;
ActorNameTag_t     s_nameTag   = nullptr;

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

std::string actorName(void* actor) {
    if (!actor) return {};
    if (s_nameTag) {
        auto name = cleanName(s_nameTag(actor));
        if (!name.empty()) return name;
    }
    const auto& playerName = static_cast<bedrocktools::sdk::Player*>(actor)->name();
    if (!playerName.empty() && playerName.size() <= 256) return cleanName(playerName);
    return {};
}

} // namespace

ReplayRecorderModule* ReplayRecorderModule::s_instance = nullptr;

ReplayRecorderModule::ReplayRecorderModule()
    : Module("Replay Recorder",
             "Turn on to start recording player movement, turn off to save it to /sdcard/games/BedrockTools/replays.") {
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

    bedrocktools::events::bus().subscribe<bedrocktools::events::LocalPlayerTickEvent>([](auto& event) {
        if (s_instance && s_instance->enabled) s_instance->onLocalPlayerTick(event.player);
    });
}

void ReplayRecorderModule::onEnable() { startRecording(); }

void ReplayRecorderModule::onDisable() { stopAndSave(); }

void ReplayRecorderModule::startRecording() {
    std::lock_guard<std::mutex> lock(mMutex);
    mTracks.clear();
    mStart = std::chrono::steady_clock::now();
    mTickCounter = 0;
    mRecording = true;
}

void ReplayRecorderModule::onLocalPlayerTick(void* localPlayer) {
    if (!mRecording || !localPlayer) return;
    if (++mTickCounter < std::max(1, sampleTicks)) return;
    mTickCounter = 0;

    const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - mStart).count();
    if (maxMinutes > 0 && ms > maxMinutes * 60000.0) return; // limit reached: keep what we have

    const auto* level = static_cast<const bedrocktools::sdk::Player*>(localPlayer)->level();
    std::vector<void*> actors;
    if (level && s_actorList) actors = s_actorList(level);

    std::unordered_set<void*> seen;
    seen.reserve(actors.size() + 1);

    std::lock_guard<std::mutex> lock(mMutex);
    auto add = [&](void* actor, bool trustedPlayer) {
        if (!actor || !seen.insert(actor).second) return;
        if (!trustedPlayer && (!s_isPlayer || !s_isPlayer(actor))) return;
        const std::string name = actorName(actor);
        if (name.empty()) return;
        const auto p = static_cast<bedrocktools::sdk::Actor*>(actor)->position();
        mTracks[name].push_back(Sample{ms, p.x, p.y, p.z});
    };
    add(localPlayer, true);
    for (void* actor : actors) add(actor, false);
}

void ReplayRecorderModule::stopAndSave() {
    if (!mRecording) return;

    std::unordered_map<std::string, std::vector<Sample>> tracks;
    {
        std::lock_guard<std::mutex> lock(mMutex);
        mRecording = false;
        tracks.swap(mTracks);
    }
    if (tracks.empty()) return;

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
            points.push_back(point);
        }
        track["points"] = points;
        track["inventory"] = nlohmann::json::array();
        trackArray.push_back(track);
    }
    j["tracks"] = trackArray;
    j["keyframes"] = nlohmann::json::array();
    j["resourcePacks"] = nlohmann::json::array();
    j["voice"] = nlohmann::json::array();
    j["blocks"] = nlohmann::json::array();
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
}

void ReplayRecorderModule::saveConfig(nlohmann::json& j) {
    Module::saveConfig(j);
    j["sampleTicks"] = sampleTicks;
    j["maxMinutes"] = maxMinutes;
}
