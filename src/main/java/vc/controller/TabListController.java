package vc.controller;

import io.github.resilience4j.ratelimiter.annotation.RateLimiter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.tags.Tags;
import org.jooq.DSLContext;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import vc.service.TablistRenderService;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static vc.data.dto.Tables.*;

@Tags({@Tag(name = "TabList")})
@RestController
public class TabListController {
    private final DSLContext dsl;
    private final TablistRenderService tablistRenderService;

    public TabListController(final DSLContext dsl, final TablistRenderService tablistRenderService) {
        this.dsl = dsl;
        this.tablistRenderService = tablistRenderService;
    }

    public record TablistResponse(List<TablistEntry> players, String header, String headerComponent, int count, int prioCount, int nonPrioCount, int botCount, OffsetDateTime time) { }
    public record TablistEntry(String playerName, UUID uuid, boolean prio, boolean bot) { }

    @GetMapping("/tablist")
    @RateLimiter(name = "cached")
    @Cacheable("tablist")
    @ApiResponses(value = {
        @ApiResponse(
            responseCode = "200",
            description = "List of online players. Also includes info about player prio and bot status as well as header text",
            content = {
                @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = TablistResponse.class)
                )
            }
        ),
        @ApiResponse(
            responseCode = "204",
            description = "No data",
            content = @Content
        )
    })
    public ResponseEntity<TablistResponse> tablist() {
        List<TablistEntry> players = dsl.selectFrom(TABLIST_INFO)
            .fetch()
            .stream()
            .map(t -> new TablistEntry(t.getPlayerName(), t.getPlayerUuid(), t.getPrio(), t.getIsBot()))
            .sorted((a, b) -> a.playerName().compareToIgnoreCase(b.playerName()))
            .toList();
        if (players.isEmpty()) {
            return ResponseEntity.noContent().build();
        }
        var time = dsl.select(TABLIST.TIME)
            .from(TABLIST)
            .orderBy(TABLIST.TIME.desc())
            .limit(1)
            .fetchOne()
            .component1();
        int prioCount, nonPrioCount, botCount;
        prioCount = nonPrioCount = botCount = 0;
        for (int i = 0; i < players.size(); i++) {
            TablistEntry player = players.get(i);
            if (player.prio()) {
                prioCount++;
            } else {
                nonPrioCount++;
            }
            if (player.bot()) {
                botCount++;
            }
        }
        var tablistTextRecord = dsl.selectFrom(TABLIST_TEXT)
            .orderBy(TABLIST_TEXT.ID.desc())
            .limit(1)
            .fetchOne();
        return ResponseEntity.ok(new TablistResponse(
            players,
            tablistTextRecord.getHeaderText(),
            tablistTextRecord.getHeaderJson(),
            players.size(),
            prioCount,
            nonPrioCount,
            botCount,
            time
        ));
    }

    @GetMapping("/tablist/info")
    @RateLimiter(name = "cached")
    @Cacheable("tablist")
    public ResponseEntity<TablistResponse> tablistInfoLegacy() {
        return tablist();
    }

    @GetMapping("/tablist/render")
    @RateLimiter(name = "cached")
    @ApiResponses(value = {
        @ApiResponse(
            responseCode = "200",
            description = "Image of the in-game tablist with all online players",
            content = {
                @Content(
                    mediaType = "image/png",
                    schema = @Schema(
                        type = "string",
                        format = "binary"
                    )
                )
            }
        ),
        @ApiResponse(
            responseCode = "204",
            description = "Tablist has not been rendered yet",
            content = @Content
        )
    })
    public ResponseEntity<byte[]> tablistRender() {
        var rendered = tablistRenderService.getRendered();
        if (rendered == null) {
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok()
            .contentType(MediaType.IMAGE_PNG)
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=tablist.png")
            .cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)))
            .lastModified(rendered.renderedAt())
            .body(rendered.png());
    }
}
