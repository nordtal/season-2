package eu.nordtal.season.database;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Freezes every released migration byte for byte, as Flyway checksums the whole file.
 * A new migration adds a line. A change to a released one needs a new migration.
 */
class MigrationsAreImmutableTest {

    /** The SHA-256 of every file in {@code db/migration}, in version order. */
    private static final Map<String, String> FROZEN = new LinkedHashMap<>();

    static {
        FROZEN.put("V1__schema.sql", "718d3df7bbce1903b5d1cc82c83abb080504bc2db57f15053f5af797ea62a107");
        FROZEN.put(
                "V2__bot_reads_the_milestone_track.sql",
                "49cbf2fccb6d506c021acfb4dacecaf8d4153f951c5fd55b229d03999d9e0cf4");
        FROZEN.put(
                "V3__table_comments_name_steward.sql",
                "7d87a6342e09b1693c4822884f70a99ddf9cf1ba96377deb8b0fd83c8912ef96");
        FROZEN.put(
                "V4__the_run_inbox_is_stewards.sql",
                "2150325b77eaf1420c53d9f9d03a9db1d813f7a892872d7c529a60a870a0a6ad");
        FROZEN.put(
                "V5__settings_live_in_the_database.sql",
                "522be0eaa123914439838988afd2d34ae1198bce938f97733e48d200e5df9411");
        FROZEN.put(
                "V6__an_override_may_precede_its_group.sql",
                "8dd54db7d52b1a8be2d2efca09fe0bc47334329a6cfe5e39e73199ed3f7db1a6");
        FROZEN.put(
                "V7__the_allowlist_is_a_network_setting.sql",
                "0018fffe73e02297107a270a6c9a4af9f33e7c7a7c4424ce7d9e221261283f20");
        FROZEN.put("V8__alerts_have_one_path.sql", "e3e2a23c14bf175f74c576280932acfc489484010eaf10f7bb4173d9fc0d9d4c");
        FROZEN.put(
                "V9__every_kind_of_run_is_a_row.sql",
                "a687d46f12a09a569fbea4e2bce552d6d09db368a1fd3e9acdc0227d5beb589b");
        FROZEN.put(
                "V10__steward_logs_in_as_its_own_role.sql",
                "be687eab3050c1c2a7cbabe85dfc31974e53ccb5c027dcd1aa13945625efd177");
        FROZEN.put(
                "V11__a_run_can_be_handed_to_a_one_shot.sql",
                "853ad5f3c3ce00d831b923ab75c9d3e6bacc47caf791df1418b7b6f0a04baa91");
        FROZEN.put(
                "V12__a_file_names_the_release_that_installed_it.sql",
                "be9d5bcdbec3681d1df30ea7f1d64d07898e447b2091bb414b7d4cf11288822f");
        FROZEN.put(
                "V13__steward_books_a_payment_in_one_transaction.sql",
                "ecadf24a178b9688313ef944dd24439be37125f989e166d62d7a901ffc28c8c8");
        FROZEN.put(
                "V14__a_journal_line_is_typed_values.sql",
                "58af9e2ad0f73c1f3f6f45653c6d324e706181663525a8920f771668b8c1fa1c");
        FROZEN.put(
                "V15__an_added_plugin_records_its_actor.sql",
                "76995605d1c802e7e7eacbfbf56337b658e82bf4dab8baf3e35426049f2a19e6");
        FROZEN.put(
                "V16__servers_publish_their_game_data.sql",
                "205a5fb469cd84081c3887bc0a8014b6ce87e80aa5cebacb4ffb92ace91590d5");
        FROZEN.put(
                "V17__message_overrides_live_in_the_database.sql",
                "a9289056b9c6988297d9ca91d2460ae061688eda7d46cd6ea59602c9ea534236");
        FROZEN.put(
                "V18__a_player_reads_in_a_language_and_zone_of_their_own.sql",
                "5582cf14c510c3a593a44a4fab8055a510d0a99e4d052071bebf0a15f1c49d19");
        FROZEN.put(
                "V19__a_server_is_never_asked_to_reload.sql",
                "fc25769b00b0ffd55762fd2282faf8e2ccdfb2e4bee52370222e970725a893a2");
        FROZEN.put(
                "V20__an_override_keeps_the_text_it_replaced.sql",
                "e45ee47a8231c142f97e7a9a13f17f4ac02be7b57927dac425f697a39681da12");
        FROZEN.put(
                "V21__a_journal_line_is_a_message.sql",
                "fa2fd47beea3188005e80602947d60a6bded4d1cca561bb9988e0551008c0b6d");
        FROZEN.put(
                "V22__an_alert_is_told_in_messages.sql",
                "6d8f2046172e14797c131a2e886e270e1f66658ac1703051b70b1baeedad7a98");
        FROZEN.put(
                "V23__prestige_is_the_networks.sql",
                "ae5301f4645517cdc1b7c18a523341e250ed7c2feb39f358287d18670d6b53bb");
        FROZEN.put(
                "V24__an_announcement_is_a_message.sql",
                "c2357b454d3ad88ee2ed6a7569224ad02a04f91da8c6639bbaddb92e9a3ce96b");
        FROZEN.put(
                "V25__an_admin_previews_a_text_where_it_is_shown.sql",
                "5ba3313e1a2a338cadfd283fde22794d3615e6c702836fdd96d6a46038cd84e2");
        FROZEN.put(
                "V26__a_run_report_is_told_in_messages.sql",
                "27ebdea354065693da714bc950b106218c173c155e71677a9d1fa5188fdf3adb");
        FROZEN.put(
                "V27__steward_s_old_role_holds_nothing.sql",
                "d6900e6f7cbb31b1e1d9e5392f138386af53fbcaf431c656c28b11659bc0ee7a");
        FROZEN.put(
                "V28__registration_is_the_bots_and_named_by_game.sql",
                "fb9850f0bc6d532131d64d99e2cce77b8e4b45cc4bd9f9ccfe8e4eb4676c35b4");
        FROZEN.put(
                "V29__the_bot_finds_its_roles_by_name.sql",
                "3de63a72c2ab0552d89ffae6e3d9a161a4fbd4374be2e35f3a3cc613f23ff507");
        FROZEN.put(
                "V30__servers_publish_their_command_trees.sql",
                "120f4e6b38f5a65c9b50ed73e489fb045d2d2dce1b3d5bda4dd8007bb9a3e16b");
        FROZEN.put(
                "V31__registration_has_one_shape.sql",
                "f38f4a96a902127c552dee1a16a8e350660b1d59be116bf1bc493d281c306fa0");
        FROZEN.put(
                "V32__only_steward_writes_settings.sql",
                "63e1642daaced7efad1283a27ac71b07912e4f5690a5a08514fd11734e781c72");
        FROZEN.put(
                "V33__the_bot_s_role_ids_are_its_own.sql",
                "42175449658e239ccc44d2281d18b34b2209db2a75df8e9f172682da599d4b99");
        FROZEN.put(
                "V34__a_session_row_keeps_the_hash_of_its_cookie.sql",
                "f6908deaacb44e5a7055da3f123955cd0ad1872e4421259d4d70184a6613816e");
        FROZEN.put(
                "V35__an_icon_sheet_records_the_painter_that_drew_it.sql",
                "bd8aedee7289e7cc579447b1642091386bf20350fd1db14e2264a0a533362f73");
        FROZEN.put(
                "V36__the_bot_publishes_the_guild_s_channels.sql",
                "a157c7b8853fc5161b70d62cd7b7b9b418fedf14b1eb141f337ba69756f7b3c9");
        FROZEN.put(
                "V37__a_run_s_notes_are_records.sql",
                "c900e8717a707b5f654cce80af1f53fbe2da6119991fd0dd1c8bb83b46748935");
        FROZEN.put(
                "V38__a_dead_resource_pack_is_an_alert.sql",
                "0401ccd70fbc8f3aedf111ebf417c11dcaf5caf6a93e3289f23e4e4f38255568");
        FROZEN.put(
                "V39__a_step_up_holds_as_long_as_it_was_granted.sql",
                "2c7f542ec54500ffd1c9bf0b9a14f07bc846fee391eec8aac8ab0b20816d2fc6");
        FROZEN.put(
                "V40__an_authenticator_app_is_a_second_factor.sql",
                "5bdb3dbd19c8b66d9d1f2bbecd018391a860ff3604a75ccf1de1bc37d6b72feb");
        FROZEN.put(
                "V41__a_journal_line_keeps_its_reference_and_days.sql",
                "62fa760cd0dfd61250f62edaca8469f09ee9a12d1a021df6974fc10a9183b216");
        FROZEN.put(
                "V42__the_bot_writes_journal_lines_of_its_own.sql",
                "11e48f2e97f9a46b8489b452e6219f81f71d5d4895cdadfccd686efc549824c8");
        FROZEN.put(
                "V43__a_failed_run_s_alert_is_titled_as_its_card_is.sql",
                "49ba27ce176a9086e1d71b9ed20e4d406763dce961b665006055f267bc919fe7");
        FROZEN.put(
                "V44__an_alert_keeps_what_it_measured.sql",
                "0040a2862118270df0ddb170b73fce9c48a94014f0bb1973c4313333a49be6cf");
        FROZEN.put(
                "V45__a_start_up_install_is_a_run.sql",
                "c69b0a1749a71a967c5f3e809e62e1c4cfc3f6c86b45ba059647be63194997f2");
        FROZEN.put(
                "V46__a_run_s_service_lines_keep_their_facts.sql",
                "7543db4e0f9ac671f3a836f1926a613fbe2a37e94420439f2a61156e3e97d46f");
        FROZEN.put(
                "V47__steward_s_old_role_is_gone.sql",
                "95df58f668b5d3ee9aaae0efaf7e3257e26a90d604cf655591f88c9738713639");
        FROZEN.put(
                "V48__a_tie_names_its_winner_as_a_member.sql",
                "b2739256a4b836d4f8d35900e5bb9705a35f3f5f8641eede9c009847d48c59ee");
        FROZEN.put(
                "V49__a_refused_tab_records_a_code_and_its_time.sql",
                "9934a646695d8b6dea8b98c374beedf3c94203aa2f50bc5f6d204b51738b71ca");
        FROZEN.put(
                "V50__an_aura_change_records_its_cause_as_typed_values.sql",
                "f23364d82220505b131983c64f4fcb63492ac5d79cd3d7b6ccc8bdb7ee571085");
        FROZEN.put(
                "V52__a_key_s_transports_and_a_browser_s_device_are_one_value_per_column.sql",
                "bedc1d35da3fa162419892b55d2d9db91f5625d46962343ccbcd1309f9a1b6f6");
        FROZEN.put(
                "V53__the_texts_an_override_replaced_are_a_row_each.sql",
                "8c03319bf7f74799c98d78cd991b58954a83ce77fd264389ee2632b8af1550b4");
        FROZEN.put(
                "V54__an_inbox_request_is_a_row_of_its_kind.sql",
                "25cd6783a521dd3f9394d3676be8a92ffc433ec8f4209e7f5c246e26d6da952c");
        FROZEN.put(
                "V55__the_bank_inbox_has_no_payload.sql",
                "77e74337ab65deed666f6cfb7261f3b2bc793997f12db438d4fff7ccf5d7fe27");
        FROZEN.put(
                "V60__the_journal_is_entries_with_typed_detail_rows.sql",
                "a884647a284a6b27c393eeb583966557097e1db7d178a443bb7db283e4332343");
        FROZEN.put(
                "V70__a_run_s_steps_and_facts_are_rows.sql",
                "d9b616c9b269fe9dce81d54e86fa9f6d5fca70459a4d3dedeba7394e374f90e0");
        FROZEN.put(
                "V71__a_discord_layout_is_stored_as_an_editor_rebuilt_it.sql",
                "8c3cc78c3ff1d82c64fb3814819406cde554f0da76a91eb7b19698f4e555631b");
        FROZEN.put(
                "V72__an_admins_discord_document_is_stored_whole.sql",
                "a992caab55d4592394ecbeb49848865bcd88d126fbcec738b3b656a56bf481b5");
        FROZEN.put(
                "V73__a_server_tries_a_settings_change_before_it_is_saved.sql",
                "09d953945d0ec6508f4152d6fbe4b2454d4691c37cd778808fa496dd96175ff1");
        FROZEN.put(
                "V74__the_rebuilt_layout_tables_are_gone.sql",
                "f89028916eff562514fe77a7d476bb5210739361b7603dbfad8c99fa8fe9a002");
        FROZEN.put(
                "V75__a_player_keeps_a_survival_and_a_creative_state_per_server.sql",
                "b43a18e0bb61b9ad80f3b00ae3099807eba7e0663283cc14b0e6d4babb242c4d");
        FROZEN.put(
                "V76__every_save_of_a_document_is_kept_as_a_version.sql",
                "c9010d38696bdb71c2918ad9db819ed80f58ca0f0b0fadb1ec3c42ef08b157a8");
        FROZEN.put(
                "V77__a_shared_part_is_a_part_documents_copy.sql",
                "2a5edf98cc3c8182ca5230ff358dd99b37604701a82a74f80ac996d9cc76805d");
        FROZEN.put(
                "V78__an_overrides_hash_comes_from_the_texts_it_replaced.sql",
                "4de798f4c95dc7110ec9437322a1c4135afe56a22c9d63b5639ae5a48d9de310");
        FROZEN.put(
                "V79__backup_archives_are_a_catalogue_and_a_failed_tool_keeps_its_exit_code.sql",
                "a1f8fa9f3557291a2e2f05df9b196f42a111d91b341ad30f825a763e4181e32d");
        FROZEN.put(
                "V80__an_admin_sets_aura_and_spins_in_steward.sql",
                "6231ac3ad2b0bc99f02db849a12e20818af79ed36afdd2464c26a6e6f6016a13");
        FROZEN.put(
                "V81__an_alert_is_a_journal_entry_with_a_level_and_measures.sql",
                "96f05e520b443d4aef9a5d14d57fb85514933e5b725954c76c81537d24e5b8f8");
        FROZEN.put(
                "V82__a_settled_inbox_request_keeps_typed_answers_and_a_reason_code.sql",
                "5d56c277f42c9158642c5004f2cfc4ac6e6850ba59da9f3bf96c3b01477f51a5");
        FROZEN.put(
                "V83__a_resolve_step_names_a_velocity_ahead_of_its_api_and_a_dump_names_no_service.sql",
                "d2df0ffae40f48cfe7182c7ecb3e2dda96dab8748ddb7cef26c0adce352e7db1");
        FROZEN.put(
                "V84__an_admin_s_setting_value_is_one_row_per_value_entry_and_field.sql",
                "2704a45281d418f1de8dae7ceadaa4a6484a2a2e1de997e1bdff13f3c98af046");
        FROZEN.put(
                "V85__a_resolve_step_s_image_is_pulled.sql",
                "e83ec75a2cafa283edb778ec41e37edfd4f3c735553f037ec93cc72a039aa65f");
        FROZEN.put(
                "V86__steward_shows_and_edits_a_player_s_survival_and_creative_states.sql",
                "f61f92d334ca69c007f38c4b4d75881fab111efd38a2b78ff629d03fc047e38b");
        FROZEN.put(
                "V87__an_announcement_is_a_row_per_language.sql",
                "0541c1deac1686f4182c5edd7e74674b9138041cd8209681bafb4a706cb8a2f8");
        FROZEN.put(
                "V88__a_text_preview_is_a_row_with_its_examples.sql",
                "6018a136e63b3ff69b8c2be2adaefcdef51536d8ec4078f69593400f3bb9f9e0");
        FROZEN.put(
                "V89__the_proxy_records_when_a_player_was_last_online.sql",
                "875d48f38dc92c5fdff3ebdc5f166e89c85d9f64aa06d7eedcd36e3516d861f0");
        FROZEN.put(
                "V90__setting_override_no_longer_holds_a_value.sql",
                "076cc76109755df053b40b103847d34904686dbc77f7fbeb501dfcfef256bf1c");
        FROZEN.put(
                "V91__a_run_s_request_is_its_kind_and_its_rows.sql",
                "73e429d65777fdad44e8fdb0e753f5e504ef35a7099c63e4904ee33da32cb7d4");
        FROZEN.put(
                "V92__the_run_inbox_drops_its_report_columns.sql",
                "279a03a7e6d4467ec3130853f441e90a71cc0a1d39dc96e7bc73686b4c90eb94");
        FROZEN.put(
                "V93__a_document_preview_is_a_row_with_its_draft.sql",
                "578d542a1a88bf15c99e738334f69e19f1bc2ae19a1cb4b84b6892cfa06e1ddc");
        FROZEN.put(
                "V94__a_shared_part_is_drawn_where_a_document_names_it.sql",
                "449f7edb26be039ee6e3d29b708ec4e2650cb704327e8706c3da6e1742e8a1f3");
        FROZEN.put(
                "V95__a_resolve_step_names_a_missing_secret.sql",
                "4844d28c32f826ab02f89ec2fc4e4d3794434d251f1e5e0c878be6188180a027");
        FROZEN.put(
                "V96__a_duel_records_the_kit_it_was_fought_with.sql",
                "47ca5a742ecac9493725cd1a50311ce552aeb4b951b4fe7eac64889e41d307ab");
        FROZEN.put(
                "V97__an_admin_edits_a_survival_inventory_in_the_game.sql",
                "d2876533acb28e5a4a924c3ae31c0e93d40fd809c24c5303033dc03989ecf590");
        FROZEN.put(
                "V98__a_settings_refusal_names_its_setting_and_rule.sql",
                "6073c48515b63939cf727ecae7892600515e88086fcb905789e3667cbdcaa43f");
        FROZEN.put(
                "V99__an_announcement_is_a_draft_with_a_channel_per_language.sql",
                "d9d7ba140e681d42bfa47b8fe0e1ff534395a969f9c31629186354152d0f2510");
        FROZEN.put(
                "V100__the_spawn_names_its_protected_areas_and_the_nordtal_spawn.sql",
                "d2281359b6ea12455bc07671e89c678bb2d6b3d8b4def776cf9d96105d095dcd");
        FROZEN.put(
                "V101__station_rails_join_the_rails_between_them_into_networks.sql",
                "fc79277cc747e15d5f14ea75b1b5a325176f6d965f4028ad56996fdd81e5a921");
        FROZEN.put(
                "V102__a_player_names_a_station_and_keeps_favourite_stations.sql",
                "e189c81e2aff955176d9b25f900908502bc4e9930a1465282147429d83b9175e");
        FROZEN.put(
                "V103__the_wheel_opens_from_single_blocks.sql",
                "80eb0ff21e2337600ce2de4852638a549b75725acda945d7720d51dbf03dbd87");
        FROZEN.put(
                "V104__an_admin_takes_a_wheel_prize_in_from_the_game.sql",
                "10da8037fdf7a6f2ce3e57fd4b1e1878764dbb2991d21fb6f15c0e0c0a004b5d");
        FROZEN.put(
                "V105__steward_withdraws_a_hunger_games_question_it_asked.sql",
                "8e3fa809a4bde08a143a474248984de34f9c744a4fb8e5f22060fe9835697631");
        FROZEN.put(
                "V106__an_admin_takes_a_duel_kit_item_in_from_the_game.sql",
                "edd9da6a8dc1e42c568442c55d1f72f3203713e414dc54e701a311d915b4d093");
        FROZEN.put(
                "V107__prism_logs_the_smps_block_changes_in_a_schema_of_its_own.sql",
                "c346da086a7711162bd02ccebe5e7f4cb4f94f02d235503a02a9ddb24ac3e87f");
        FROZEN.put(
                "V108__a_duel_record_names_its_kit_only.sql",
                "d4f6ae13d73c9f14cf7715b0c165839c55c2983169416cf0c6e48104b9b9e06d");
        FROZEN.put(
                "V109__a_spawn_station_has_no_owner_and_an_owner_hides_a_station.sql",
                "4b6dd7cb492c5f1bda8e528386c4b547985b787048aae33f372fefb1b48b0609");
        FROZEN.put(
                "V110__the_old_spawn_and_wheel_setting_names_and_the_corners_rule_leave.sql",
                "efaf2b531f7364979472206c5477e84301acd4cd01d6b408dd38bdb3550e7633");
        FROZEN.put(
                "V111__a_settings_refusal_always_names_its_setting_and_rule.sql",
                "7af4f4696617f3df35fcb8ace360182ac4726f2484b9f348b94abd1f7b0954dd");
        FROZEN.put(
                "V112__steward_resets_the_smp_milestone_track.sql",
                "6b05075430fc59f0a5ff3a7bd7955aba84ad0341007aa8d673c80a3e22190f54");
        FROZEN.put(
                "V113__launch_date_maintenance_and_mode_replace_the_season_phase.sql",
                "d356ff9fa054fab88179020b967dd94e6481383151ee9086da310e9ed05defdc");
        FROZEN.put(
                "V114__the_free_text_detail_of_a_settings_refusal_leaves.sql",
                "30af9a0861105a8ba679fd2465413c9b1e70cec650ce67329e537a50befb030f");
        FROZEN.put(
                "V115__the_season_phase_s_journal_entries_and_refusal_leave.sql",
                "00b03f8021790b4847bec37e866507b3c48bd714ad4924848e56d6518b114a25");
        FROZEN.put(
                "V116__the_smp_s_saved_places_leave.sql",
                "f11d612776650e2abde8d6cf31f1361097f4976edc65efca364862728340c87c");
        FROZEN.put(
                "V117__the_bot_keeps_each_run_s_card.sql",
                "577018260dbce1650bd2a63e1eb52ace48ab30b74dbbc13727825fec4977af2a");
        FROZEN.put(
                "V118__the_season_phase_s_tables_leave.sql",
                "b316e42fed20f30531ebcbd55a682bfce68eefbd2f0207c61d4654e566a52db2");
        FROZEN.put(
                "V119__a_run_names_lost_players_and_a_standby_of_another_protocol.sql",
                "1632e514a62534ee6e2a9242ac26c9f9882a9ec2ec9df6871ebc1b330dc6666b");
        FROZEN.put(
                "V120__steward_agent_records_each_pack_build.sql",
                "89607d3a3b73bb3b4d7ff48d9e56d91dca9ebb9d4db5fea4561027a2afe2e162");
        FROZEN.put(
                "V121__a_live_swap_sends_the_current_pack_to_the_smp.sql",
                "d5343008908cc6bc72d2022ae4076ef9e58a86482d2221b51300ed7ed69c8a2b");
        FROZEN.put(
                "V122__smp_reads_the_pack_a_live_swap_sends.sql",
                "9468d497c232fdfb5131ea4c8bf80a1800dc694474142eabc0f966daa9be05f8");
        FROZEN.put(
                "V123__an_admins_ask_for_a_pack_build_is_a_row.sql",
                "56a0f3274dcf6db1e5eea2ec79f5d54a81d1f93bfe642685ccf62bd3a349f430");
        FROZEN.put(
                "V124__the_bot_knows_which_run_cards_show_the_run_s_end.sql",
                "9a4026387502285efaa485bb4007ebec370b8e3838b21be71bc786c0b43f13fd");
        FROZEN.put(
                "V125__the_proxy_keeps_the_name_each_account_last_joined_with.sql",
                "dddfbc79d96c9d2b48610bfa1eab6fad30edc8e2f71faf6d110a0dd5eb56c330");
        FROZEN.put(
                "V126__a_refused_step_keeps_the_answer_it_got.sql",
                "d975c1688fb0f358c92df5dd8cae1785630220d8253c3d604ed13414d193b5ac");
        FROZEN.put(
                "V127__a_member_chooses_a_country_which_sets_the_time_zone.sql",
                "8be51506298337116e5da7aadf98ab36526bf4a3f9ea00be16953a8c8e01db15");
        FROZEN.put(
                "V128__a_player_s_move_survives_a_proxy_restart.sql",
                "7b978d6cf66adfacb07594c5d2a21a66107ebc0bd2c6aac89f96ff087dd4b49c");
        FROZEN.put(
                "V129__an_admin_places_npcs_that_talk_with_players.sql",
                "b18363e15d2756951402f0df3d83e10b68e589cb075362e0e43594e18594624c");
        FROZEN.put(
                "V130__an_admin_takes_a_position_in_from_the_game.sql",
                "5c2e6a633602c9745b6fdf3bc7a2692c9bdadea1ba68ebf579bd0631590e6f34");
        FROZEN.put(
                "V131__a_player_s_country_flag_shows_in_the_game.sql",
                "14b089950a2f5fc4c7fd513f44a44b091fe6433b7bf5409aba72ef14dda51db9");
        FROZEN.put(
                "V132__npc_skins_menus_and_steward_previews.sql",
                "5ebbdaddceef5a87fe209134690ec8a4e14d10bb6dd009e48ff510d4630e0995");
        FROZEN.put(
                "V133__smp_no_longer_publishes_its_npc_group.sql",
                "0b510c9d22d35fad4a9d7a0ae6059e0e907aa1e47066c3898acea1590d076c46");
        FROZEN.put(
                "V134__the_spawn_station_stands_on_the_station_called_spawn.sql",
                "246cf7fcea4b20d85ae494efaab9fb4213c256068ba012383fdad5fd844e7ce3");
        FROZEN.put(
                "V135__smp_holds_items_until_players_join.sql",
                "0b8d4ee4a8dfb674b0ea9af8327939c50765a2adedf2407583a202af2ec897c4");
        FROZEN.put(
                "V136__each_service_writes_only_its_own_setting_groups.sql",
                "63952d028fc90f9c873d774623987ae2d8efa3abdc22b521e445287bc7d0ac39");
        FROZEN.put(
                "V137__npcs_choose_their_plate_and_portrait_artwork.sql",
                "5b1eda279bb351f80571734894ef30a7e644c4f0d6b7be962ca9a00b8cbf301a");
        FROZEN.put(
                "V138__smp_holds_explorer_maps_until_handout.sql",
                "b603a38418de2de057b073168f590831b038737dbebc3ecdec9aefd04533fcff");
        FROZEN.put(
                "V139__a_pack_build_records_the_npc_artworks_it_draws.sql",
                "a4ac2c8d1d6e3445bd046a097f201b5fc93f6fb65f5f770acd261b3d79910ae3");
        FROZEN.put(
                "V140__the_settings_and_roles_the_country_onboarding_replaced_are_deleted.sql",
                "a7882fe435d62fdc26b91cb7ac4056b2a04b8b67035dde9730c5e8d779456572");
        FROZEN.put(
                "V141__every_npc_name_plate_is_a_pill.sql",
                "f4f4c37758a16e35e156074ad667fa1c7187f38c850e9344cf995e68f4f6fc9f");
        FROZEN.put(
                "V142__an_admin_shapes_areas_in_the_game.sql",
                "a1f4e1983556a0896c0b8a940ce7dd5082c729e171cd6962d2d631db718e92e2");
        FROZEN.put(
                "V143__milestones_open_border_regions_and_dimensions_carry_fixed_borders.sql",
                "0fe856e13ab71d6b2e45374b39481e01cf0c76d20b7cf4d1486c764a7a36d759");
        FROZEN.put(
                "V144__spawn_and_duel_areas_are_stored_as_polygons.sql",
                "7e05c2707a32f9ed81cb11d094a679fbf0eeb03ea3532769faea0bbfe3c99ba4");
        FROZEN.put(
                "V145__a_live_swap_sends_the_map_pack_beside_the_language_pack.sql",
                "071b4cbda86e54c83c8f33015bced6ab12f7ee2e3021939153d8dfd26ad94d8b");
        FROZEN.put(
                "V146__a_server_refuses_to_preview_a_menu_it_cannot_open.sql",
                "2f5b8fa4c6163ea97483e8512b01eaaeef9f37c3519ab17db8aa86b041f231cc");
        FROZEN.put(
                "V147__backups_copy_to_google_drive.sql",
                "7f0d9dc9f1709dedad3e173e2831ac5eca8905d72c6a42e28cb7260a75bf4f8f");
        FROZEN.put(
                "V148__a_duel_holds_both_stakes_until_it_ends.sql",
                "8512480ccea79def1d200b3ec747bbfeb3623bfaa405516f7dfa9cb716e5e110");
        FROZEN.put(
                "V149__an_admin_captures_spawn_exceptions_in_the_game.sql",
                "d145815c695cce7b9c1352e97757a6f29bd1f3f02d03af7955e9f2857821714d");
        FROZEN.put(
                "V150__the_npc_table_drops_its_plate_style_column.sql",
                "45ea6e888b2a592c3a62ab6fc8af43e979d3ff3919c8be4acf74c07a4e70e084");
        FROZEN.put(
                "V151__npc_dialogue_steps_hold_explicit_pages.sql",
                "d1069255da98120fa94aed8e5d908dd850d60067e87996a303f2f730ed48ccab");
        FROZEN.put(
                "V152__an_admin_creates_and_versions_plain_text_building_blocks.sql",
                "02f2cdf86f2edfa3601babd51ec70e669b4c9715ec4f9f75c9297c1f57062f2e");
        FROZEN.put(
                "V153__every_save_of_a_message_override_is_kept_as_a_version.sql",
                "76f552083eda468349000f70394bc705ba5c8d18c1627f6b9af66e2062a42f00");
        FROZEN.put(
                "V156__announcement_language_tags_follow_locales_pattern.sql",
                "3f2bc56dd81416248a0dd4ba29e8479a4cc3ac1daf19e61ef0328c51674fb0d1");
        FROZEN.put(
                "V157__each_service_reports_its_own_state_on_shared_setting_groups.sql",
                "a2a2b651e2cd7ff79362c83ca3bfc4de91c9847e025176c468aed044a0d2226c");
        FROZEN.put(
                "V158__the_agent_publishes_built_packs_in_their_own_table.sql",
                "3e1d0db67fb3e3d16ceeb1028e2c4aa9081324ab78332490f15ae07510fc2502");
        FROZEN.put(
                "V159__network_colours_and_sounds_seed_from_service_overrides.sql",
                "6aa06f4559cd54c1d235039bf33b802dabfcba9f2ef53ee80bbd64208a6ecbc2");
        FROZEN.put(
                "V160__announcements_can_be_scheduled_edited_and_templated.sql",
                "7284f20063fadb43524126df746206ddafab6985a0473568e0fa29d017be56ea");
        FROZEN.put(
                "V161__network_backup_seeds_from_service_overrides.sql",
                "4ef4938f6da96eaf1d39c5a27492aa88ddee672746fa9299ce041c88606f6323");
        FROZEN.put(
                "V162__backup_destination_journal_entries_record_their_details.sql",
                "2576a33b23106ffd89ce2c1b78494c3a200a0ba0a7bf09db1950a81ccbc74c65");
        FROZEN.put(
                "V163__failed_steps_keep_their_diagnostic_output.sql",
                "2fdda95fe300c78ceef2c266ec1755bfd9fbc43887bd57a0cfa7b97d4dfe1680");
        FROZEN.put(
                "V164__operators_can_cancel_payment_requests.sql",
                "4fd90fd3aaf8f0758adc732137e2cf3106c35207baf594c8887b884ef630db65");
        FROZEN.put(
                "V165__setting_env_overrides_and_guild_roles.sql",
                "9af5c074d26a6769ad07b970a87b395fc9355bcb7efed1562bb4212847c71c60");
        FROZEN.put(
                "V166__npc_equipment_allows_plain_catalogue_items.sql",
                "d832333098a74c2f6339cfa165fadf7b3b5b25738ec7257a30eb8a07cc37d34f");
        FROZEN.put(
                "V167__announcements_pin_discord_delivery_revisions.sql",
                "7a8565f0809a868a738c5ce67b23c6da8dee5a13027eb641334d463f4cbaaca6");
        FROZEN.put(
                "V168__manual_payment_bookings_record_the_operators_note.sql",
                "7cda7ed295c4508ed82e997f4c0a2772b504b2bf71c9cda51fb3fed4c55e555b");
        FROZEN.put(
                "V169__volume_restore_can_skip_its_pre_restore_backup.sql",
                "bef91a46da89c2d10a4dfa9d8d73451098a077174c3337479dbe5f642aaa83b1");
        FROZEN.put(
                "V170__a_rollback_names_the_failed_update.sql",
                "3e25eceece67002cba77eb470c6bbe141300c65c098caf8ed0e6e05cdbd711e6");
        FROZEN.put(
                "V171__payment_replacements_keep_buyer_and_bank_identity.sql",
                "223a3ff217a94cac3dc943e15f82081bc8024cc178491898cc78ddb73c903736");
        FROZEN.put(
                "V172__steward_keeps_confirmed_inventory_removals.sql",
                "7c7f298793329dec46dd1d9d21c3d9cd52120e4091a575f64839bcbb2420cb50");
        FROZEN.put(
                "V173__an_admin_tests_an_approved_announcement_payload.sql",
                "497aebeb62a7e871d488563b7fbc911ec073409faa0ec78ad0b3da9f37cc9a3a");
        FROZEN.put(
                "V174__announcement_posts_track_discord_delivery.sql",
                "35209c42d908163d008ef16a350a21643f599a41dc7937fbb975e34d2c22b9dd");
        FROZEN.put(
                "V175__announcement_edits_pin_revisions_and_observe_discord.sql",
                "4c06f9c919982f77c20f669fd04e2b7a9c6cdb183a44e77ff0cd1e275ab2e011");
        FROZEN.put(
                "V176__pack_builds_and_exact_pack_offers.sql",
                "cf5876c55353161640fa35baf3804de30b27f6cc268b2a59f99cee86c89a7aeb");
        FROZEN.put(
                "V177__milestones_track_state_and_guarded_operations.sql",
                "24d5644098387f00bc2192fef7f938dac3614512f4eec45d3911e2afb223f8a2");
        FROZEN.put(
                "V178__purchase_refused_condition_is_named_temporary.sql",
                "52a5f6090906073f10475e6a97469ff0dc1506ceecb049a5f7d5def212d7d8b6");
        FROZEN.put(
                "V179__offsite_backups_use_age_and_verified_drive_proof.sql",
                "483485b569fa33bc57c97b864f22fd97d6e770083711959f0384e5a642c3db83");
        FROZEN.put(
                "V180__retired_tables_policies_and_settings_contract.sql",
                "5d42040c7a02ee2843844e40030c60c0b97049c8a44c37b9aff9afba46eb437e");
        FROZEN.put(
                "V181__service_restart_marks.sql", "96a3577bd50674c59e51f86e125854284e577d30ef817263dd9e79420d3f087a");
        FROZEN.put(
                "V182__retire_hunger_games_runtime_state.sql",
                "4d44efb8ee845f5ef47d8d28254843d21330b0a0e38f60704cda40e0e9d891ec");
        FROZEN.put(
                "V183__smp_live_player_positions.sql",
                "9e37bbedd6a9e673368cf90a375acbeea5db363d9a2b09392e42383a3ccb32c8");
    }

    @Test
    void noMigrationFileHasChangedSinceItWasFrozenHere() {
        final Path directory = migrations();
        assertAll(FROZEN.entrySet().stream().map(frozen -> () -> {
            final Path file = directory.resolve(frozen.getKey());
            assertTrue(
                    Files.isRegularFile(file),
                    frozen.getKey() + " is gone. A released migration"
                            + " is not deleted either - the database it ran against still has its row.");
            assertEquals(
                    frozen.getValue(),
                    sha256(file),
                    frozen.getKey() + " has changed. Flyway"
                            + " checksums comments too, so every deployment that already ran this file now"
                            + " refuses to start. Undo the edit; if the schema really has to change, that is"
                            + " a NEW migration.");
        }));
    }

    @Test
    void aNewMigrationIsFrozenInTheSameCommitThatAddsIt() {
        try (Stream<Path> files = Files.list(migrations())) {
            assertAll(files.map(Path::getFileName)
                    .map(Path::toString)
                    .sorted()
                    .map(name -> () -> assertTrue(
                            FROZEN.containsKey(name),
                            name + " is in db/migration and not in this"
                                    + " test. Add it with its hash - that line is what stops the next"
                                    + " search-and-replace from walking through it unnoticed.")));
        } catch (final IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Returns the migration directory as the test classpath sees it. */
    private static Path migrations() {
        final var url = MigrationsAreImmutableTest.class.getResource("/db/migration");
        assertNotNull(url, "db/migration is not on the test classpath at all");
        try {
            final URI uri = url.toURI();
            if ("jar".equals(uri.getScheme())) {
                try {
                    FileSystems.getFileSystem(uri);
                } catch (final FileSystemNotFoundException notYetOpen) {
                    FileSystems.newFileSystem(uri, Map.of());
                }
            }
            return Path.of(uri);
        } catch (final IOException | URISyntaxException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static String sha256(final Path file) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(Files.readAllBytes(file)));
        } catch (final IOException failure) {
            throw new UncheckedIOException(failure);
        } catch (final NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
