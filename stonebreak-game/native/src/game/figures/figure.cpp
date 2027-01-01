#include "game/figures/figure.hpp"

#include "game/error.hpp"
#include "game/java.hpp"
#include "game/sbo.hpp"

#include <algorithm>

namespace stonebreak {

namespace {

// The same description Open Mason's plugin and Java's formats module have (stonebreak-formats, sbe.json).
constexpr char kDescription[] =
#include "sbe_format.inc"
    ;

const mct_format* format() {
    static const mct_format* const read = mct_format_read(kDescription);  // for good
    if (read == nullptr) throw Error(std::string("the description of .sbe files: ") + mct_last_error());
    return read;
}

}  // namespace

Character::Character(const uint8_t* omchar, int64_t size) {
    int32_t result = CC_OK;
    char_.reset(cc_char_read(omchar, size, &result));
    if (!char_) throw Error(cc_last_error());
}

std::string Character::graph() const {
    const char* path = cc_char_get_string(native(), CC_FIELD_ANIM_GRAPH);
    return path == nullptr || java::blank(path) ? std::string() : std::string(path);
}

sbg_measures Character::measures() const {
    cc_metrics m{};
    if (cc_char_metrics_get(native(), &m) < 0) throw Error(cc_last_error());
    return {m.eye_height, m.height, m.hip_height, m.width};
}

std::string Character::misfits(const cr_rig* rig) const {
    const Owned<cc_report, cc_report_destroy> report(cc_char_check(native(), rig));
    std::string out;
    for (int32_t i = 0; report && i < cc_report_count(report.get()); i++) {
        int32_t severity = 0, code = 0;
        const char *subject = nullptr, *message = nullptr;
        if (cc_report_get(report.get(), i, &severity, &code, &subject, &message) < 0 || severity != CC_SEVERITY_ERROR) continue;
        out += (out.empty() ? "" : "; ") + std::string(message == nullptr ? "" : message);
    }
    return out;
}

int32_t Character::joint_of(const cr_rig* rig, const char* role) const {
    const char* joint = cc_char_role_joint(native(), role);
    return joint == nullptr ? -1 : cr_rig_find(rig, joint);
}

void Figure::take_model(const uint8_t* omo, int64_t size, const ModelReader& models) {
    if (omo == nullptr) throw Error(called_ + ": it has no model");
    model = omo;
    model_size = size;
    looks_.emplace_back(kDefaultLook, std::make_shared<Model>(models(omo, size, called_), called_));
}

std::shared_ptr<const Figure> Figure::read(std::string_view bytes, const std::string& called, const ModelReader& models, bool asset) {
    const std::string lower = java::lower(called);
    if (lower.ends_with(".sbo")) return of(Sbo::read(bytes, called), called, models, asset);
    const std::shared_ptr<Figure> out(new Figure());
    out->called_ = called;
    out->asset_ = asset;
    if (lower.ends_with(".omo")) {
        out->omo_ = bytes;
        out->id = out->called_.c_str();
        out->take_model(reinterpret_cast<const uint8_t*>(out->omo_.data()), static_cast<int64_t>(out->omo_.size()), models);
        return out;
    }
    if (!lower.ends_with(".sbe")) throw Error(called + " is no .omo, .sbe or .sbo");
    if (bytes.empty()) throw Error(called + ": the file is empty");
    out->file_ = mct_open(format(), reinterpret_cast<const uint8_t*>(bytes.data()), static_cast<int64_t>(bytes.size()), called.c_str(), MCT_STRICT);
    mct_info info{};
    if (out->file_ == nullptr || mct_get(out->file_, &info) < 0) throw Error(called + ": " + mct_last_error());
    if (info.notes != nullptr) log::warn(called + ": " + info.notes);
    if (info.id == nullptr) throw Error(called + ": it has no object id");
    out->id = info.id;
    out->file = out->file_;
    out->take_model(info.content, info.content_size, models);
    for (int32_t i = 0; i < info.variants; i++) {
        mct_variant v{};
        if (mct_variant_get(out->file_, i, &v) < 0) throw Error(called + ": " + mct_last_error());
        if (v.model == nullptr) continue;
        const std::string what = called + ", look " + v.name;
        const auto its = std::make_shared<const Model>(models(v.model, v.model_size, what), what);
        const auto known = std::find_if(out->looks_.begin(), out->looks_.end(), [&](const auto& l) { return l.first == v.name; });
        if (known == out->looks_.end()) {
            out->looks_.emplace_back(v.name, its);
        } else {
            known->second = its;
        }
    }
    for (int32_t i = 0; i < info.states; i++) {
        mct_state s{};
        if (mct_state_get(out->file_, i, &s) < 0) throw Error(called + ": " + mct_last_error());
        if (s.clip == nullptr) continue;
        const auto clip = Clip::read(s.clip, s.clip_size, called + ", state " + s.name);
        if (const std::string lost = clip->unbound(out->look()->rig()); !lost.empty()) {
            log::warn(called + ": the clip of state '" + s.name + "' drives joints the model does not have: " + lost);
        }
        out->clips_[s.name] = clip;
    }
    if (info.character != nullptr && info.character_size > 0) {
        out->has_character = 1;
        try {
            out->character_ = std::make_unique<Character>(info.character, info.character_size);
        } catch (const Error& e) {
            out->unreadable_ = e.what();
        }
    }
    return out;
}

std::shared_ptr<const Figure> Figure::of(std::shared_ptr<const Sbo> sbo, const std::string& called, const ModelReader& models, bool asset) {
    const std::shared_ptr<Figure> out(new Figure());
    const mct_info& info = sbo->info();
    const bool whole = info.is_model != 0;
    if (!whole && info.mesh == nullptr) throw Error(called + " is about a texture and has no model made of it");
    out->sbo_ = std::move(sbo);
    out->called_ = called;
    out->asset_ = asset;
    out->id = out->called_.c_str();
    out->take_model(whole ? info.content : info.mesh, whole ? info.content_size : info.mesh_size, models);
    return out;
}

Figure::~Figure() {
    if (file_ != nullptr) mct_close(file_);
}

const std::shared_ptr<const Model>& Figure::look(std::string_view name) const {
    const auto it = std::find_if(looks_.begin(), looks_.end(), [&](const auto& l) { return java::equals_ignore_case(l.first, name); });
    return it == looks_.end() ? looks_.front().second : it->second;
}

std::shared_ptr<const Clip> Figure::clip(std::string_view state) const {
    const auto it = clips_.find(std::string(state));
    return it == clips_.end() ? nullptr : it->second;
}

const Character& Figure::character() const {
    if (character_) return *character_;
    if (has_character == 0) throw Error(called_ + " embeds no character definition (SBE 1.7 character.omchar)");
    throw Error(called_ + ": unreadable character definition: " + unreadable_);
}

const Character& Figure::fitting_character() const {
    const Character& c = character();
    const std::string wrong = c.misfits(look()->rig());
    if (!wrong.empty()) throw Error(called_ + ": the character does not fit its skeleton: " + wrong);
    return c;
}

cr_sockets* Figure::new_sockets(std::string_view name) const {
    Owned<cr_sockets, cr_sockets_destroy> set(mml_sockets(look(name)->native()));
    if (!set) throw Error(called_ + ": " + mml_last_error());
    if (has_character != 0) {
        int32_t unresolved = 0;
        if (cc_char_sockets_into(character().native(), set.get(), &unresolved) < 0) throw Error(called_ + ": " + cr_last_error());
    }
    return set.release();
}

const cr_sockets* Figure::sockets(std::string_view name) const {
    const Model* const its = look(name).get();
    const std::lock_guard lock(mutex_);
    auto& set = sockets_[its];
    if (!set) set.reset(new_sockets(name));
    return set.get();
}

void Figure::keep() const {
    const std::lock_guard lock(mutex_);
    if (kept_++ == 0) self_ = shared_from_this();
}

void Figure::drop() const {
    std::shared_ptr<const Figure> last;  // goes after the lock
    const std::lock_guard lock(mutex_);
    if (kept_ > 0 && --kept_ == 0) last = std::move(self_);
}

}  // namespace stonebreak
