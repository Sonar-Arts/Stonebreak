// What a sbg_content is.
#pragma once

#include "game/content.hpp"
#include "game/figures/figures.hpp"
#include "game/shapes.hpp"

struct sbg_content {
    sbg_host host;
    mason::host::Assets assets;
    stonebreak::Content content;
    stonebreak::Figures figures;
    stonebreak::Shapes shapes;

    sbg_content(mas_registry* registry, const sbg_host& h);

private:
    mason::host::AssetSource source();
};
