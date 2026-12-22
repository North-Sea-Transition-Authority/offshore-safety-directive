package uk.co.nstauthority.offshoresafetydirective.teams.management;

import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import uk.co.fivium.energyportal.starter.accounts.EnergyPortalServiceAccessService;
import uk.co.fivium.energyportal.starter.serviceproviders.EnergyPortalAccountsMessagePublishingService;
import uk.co.fivium.energyportalapi.client.RequestPurpose;
import uk.co.nstauthority.offshoresafetydirective.energyportal.WebUserAccountId;
import uk.co.nstauthority.offshoresafetydirective.energyportal.user.EnergyPortalUserDto;
import uk.co.nstauthority.offshoresafetydirective.energyportal.user.EnergyPortalUserService;
import uk.co.nstauthority.offshoresafetydirective.teams.Role;
import uk.co.nstauthority.offshoresafetydirective.teams.Team;
import uk.co.nstauthority.offshoresafetydirective.teams.TeamQueryService;
import uk.co.nstauthority.offshoresafetydirective.teams.TeamRepository;
import uk.co.nstauthority.offshoresafetydirective.teams.TeamRole;
import uk.co.nstauthority.offshoresafetydirective.teams.TeamRoleRepository;
import uk.co.nstauthority.offshoresafetydirective.teams.TeamScopeReference;
import uk.co.nstauthority.offshoresafetydirective.teams.TeamType;
import uk.co.nstauthority.offshoresafetydirective.teams.UserCancelledEvent;
import uk.co.nstauthority.offshoresafetydirective.teams.management.view.TeamMemberView;

@Service
public class TeamManagementService {

  private static final Logger LOGGER = LoggerFactory.getLogger(TeamManagementService.class);

  private final TeamRepository teamRepository;
  private final TeamRoleRepository teamRoleRepository;
  private final TeamQueryService teamQueryService;
  private final EnergyPortalUserService energyPortalUserService;
  private final EnergyPortalServiceAccessService energyPortalServiceAccessService;
  private final EnergyPortalAccountsMessagePublishingService energyPortalAccountsMessagePublishingService;

  public TeamManagementService(TeamRepository teamRepository, TeamRoleRepository teamRoleRepository,
                               TeamQueryService teamQueryService, EnergyPortalUserService energyPortalUserService,
                               EnergyPortalServiceAccessService energyPortalServiceAccessService,
                               EnergyPortalAccountsMessagePublishingService energyPortalAccountsMessagePublishingService) {
    this.teamRepository = teamRepository;
    this.teamRoleRepository = teamRoleRepository;
    this.energyPortalUserService = energyPortalUserService;
    this.teamQueryService = teamQueryService;
    this.energyPortalServiceAccessService = energyPortalServiceAccessService;
    this.energyPortalAccountsMessagePublishingService = energyPortalAccountsMessagePublishingService;
  }

  public Team createScopedTeam(String name, TeamType teamType, TeamScopeReference scopeRef) {
    if (!teamType.isScoped()) {
      throw new TeamManagementException("Team of type %s is not scoped".formatted(teamType));
    }

    if (doesScopedTeamWithReferenceExist(teamType, scopeRef)) {
      throw new TeamManagementException("Team of type %s scope type %s and scope id %s already exists"
          .formatted(teamType, scopeRef.getId(), scopeRef.getType()));
    }

    var team = new Team();
    team.setName(name);
    team.setTeamType(teamType);
    team.setScopeType(scopeRef.getType());
    team.setScopeId(scopeRef.getId());
    return teamRepository.save(team);
  }

  public void updateTeamName(Team team, String newName) {
    team.setName(newName);
    teamRepository.save(team);
  }

  Set<TeamType> getTeamTypesUserIsMemberOf(long wuaId) {
    return teamRoleRepository.findAllByWuaId(wuaId)
        .stream()
        .map(teamRole -> teamRole.getTeam().getTeamType())
        .collect(Collectors.toSet());
  }

  public Optional<Team> getStaticTeamOfTypeUserCanManage(TeamType teamType, Long wuaId) {
    if (teamType.isScoped()) {
      throw new TeamManagementException("TeamType %s is scoped, expected static".formatted(teamType));
    }

    Optional<Team> team = getTeamsOfTypeUserCanManage(teamType, wuaId)
        .stream()
        .findFirst();

    if (team.isEmpty() && TeamType.CONSULTEE.equals(teamType) && userCanManageAnyConsulteeTeam(wuaId)) {
      team = getStaticTeamOfType(teamType);
    }

    return team;
  }

  Optional<Team> getStaticTeamOfType(TeamType teamType) {

    if (teamType.isScoped()) {
      throw new TeamManagementException("TeamType %s is scoped, expected static".formatted(teamType));
    }

    return teamRepository.findByTeamType(teamType).stream().findFirst();
  }

  Optional<Team> getStaticTeamOfTypeUserIsMemberOf(TeamType teamType, Long wuaId) {

    if (teamType.isScoped()) {
      throw new TeamManagementException("TeamType %s is scoped, expected static".formatted(teamType));
    }

    Optional<Team> team = getTeamsOfTypeUserIsMemberOf(teamType, wuaId)
        .stream()
        .findFirst();

    if (team.isEmpty() && TeamType.CONSULTEE.equals(teamType) && userCanManageAnyConsulteeTeam(wuaId)) {
      team = getStaticTeamOfType(teamType);
    }

    return team;
  }

  public List<Team> getScopedTeamsOfTypeUserCanManage(TeamType teamType, Long wuaId) {
    if (!teamType.isScoped()) {
      throw new TeamManagementException("TeamType %s is static, expected scoped".formatted(teamType));
    }
    var teams = new ArrayList<>(getTeamsOfTypeUserCanManage(teamType, wuaId));

    if (teamType.equals(TeamType.ORGANISATION_GROUP) && userCanManageAnyOrganisationTeam(wuaId)) {
      // If we want org teams, and the user is a regulator who can manage any org team, include all the org teams.
      teams.addAll(getAllScopedTeamsOfType(TeamType.ORGANISATION_GROUP));
    }

    return teams.stream()
        .distinct() // Remove possible dupes from adding all scoped teams the user may already be a team manager of
        .toList();
  }

  Set<Team> getScopedTeamsOfTypeUserIsMemberOf(TeamType teamType, Long wuaId) {

    if (!teamType.isScoped()) {
      throw new TeamManagementException("TeamType %s is static, expected scoped".formatted(teamType));
    }

    var teams = new HashSet<>(getTeamsOfTypeUserIsMemberOf(teamType, wuaId));

    if (teamType.equals(TeamType.ORGANISATION_GROUP) && userCanManageAnyOrganisationTeam(wuaId)) {
      // If we want org teams, and the user is a regulator who can manage any org team, include all the org teams.
      teams.addAll(getAllScopedTeamsOfType(TeamType.ORGANISATION_GROUP));
    }

    return new HashSet<>(teams);
  }

  public Optional<Team> getTeam(UUID teamId) {
    return teamRepository.findById(teamId);
  }

  public Optional<EnergyPortalUserDto> getEnergyPortalUser(String emailAddress) {
    var energyPortalUserDtos = energyPortalUserService.findUserByEmail(
        emailAddress,
        new RequestPurpose("Find user to add to team")
    );

    if (energyPortalUserDtos.size() > 1) {
      throw new TeamManagementException(
          "More than one UK Energy Portal user exists with the email address %s".formatted(emailAddress)
      );
    }
    return energyPortalUserDtos
        .stream()
        .findFirst();
  }

  public TeamMemberView getTeamMemberView(Team team, Long wuaId) {
    var teamRoles = teamRoleRepository.findByWuaIdAndTeam(wuaId, team).stream()
        .map(TeamRole::getRole)
        .toList();

    var user = energyPortalUserService.findByWuaId(new WebUserAccountId(wuaId), new RequestPurpose("Fetch user in team"))
        .orElseThrow(() -> new TeamManagementException("WuaId %s not found via EPA".formatted(wuaId)));

    return TeamMemberView.fromEpaUser(user, team.getId(), teamRoles);
  }

  public List<TeamMemberView> getTeamMemberViewsForTeam(Team team) {
    var teamRoles = teamRoleRepository.findByTeam(team);

    Set<WebUserAccountId> memberWuaIds = teamRoles.stream()
        .map(teamRole -> new WebUserAccountId(teamRole.getWuaId()))
        .collect(Collectors.toSet());

    var epaUsers = energyPortalUserService.findByWuaIds(memberWuaIds, new RequestPurpose("Fetch users in team"));

    return memberWuaIds.stream()
        .map(wuaId -> {
          var epaUser = epaUsers
              .stream()
              .filter(user -> Objects.equals(user.webUserAccountId(), wuaId.id()))
              .findFirst()
              .orElseThrow(() -> new TeamManagementException("WuaId %s not found in EPA user set".formatted(wuaId)));

          List<Role> userRoles = teamRoles.stream()
              .filter(teamRole -> teamRole.getWuaId().equals(wuaId.id()))
              .map(TeamRole::getRole)
              .toList();

          List<Role> orderedUserRoles = team.getTeamType().getAllowedRoles()
              .stream()
              .filter(userRoles::contains)
              .toList();

          return TeamMemberView.fromEpaUser(epaUser, team.getId(), orderedUserRoles);
        })
        .sorted(Comparator.comparing(TeamMemberView::forename, String::compareToIgnoreCase)
            .thenComparing(TeamMemberView::surname, String::compareToIgnoreCase)
        )
        .toList();
  }

  /**
   * This sets the roles for a given user and team. It also validates:
   * - The given roles are valid for the team type of the given team.
   * - A user exists for the given wuaId
   * - The given wuaId can log in.
   * - The given wuaId is active.
   * - The given wuaId is not a shared account.
   * It does not, however, validate that a team has at least one access manager.
   *
   * @param wuaId The wuaId of the user who's roles we want to update
   * @param team  The team which the user roles are being set for.
   * @param roles The roles to assign to the user.
   */
  @Transactional
  public void setUserTeamRoles(Long wuaId, Team team, List<Role> roles) {
    if (!new HashSet<>(team.getTeamType().getAllowedRoles()).containsAll(roles)) {
      throw new TeamManagementException("Roles %s are not valid for team type %s".formatted(roles, team.getTeamType()));
    }

    var userOptional = energyPortalUserService
        .findByWuaId(new WebUserAccountId(wuaId), new RequestPurpose("Validate user account"));

    if (userOptional.isEmpty()) {
      throw new TeamManagementException("User account with wuaId %s does not exist".formatted(wuaId));
    }
    var user = userOptional.get();
    if (user.isSharedAccount()) {
      throw new TeamManagementException(
          "User account with wuaId %s is a shared account so can't be added to teams".formatted(wuaId)
      );
    }
    if (!user.canLogin()) {
      throw new TeamManagementException("User account with wuaId %s is not active so can't be added to teams".formatted(wuaId));
    }

    var isNewUser = teamRoleRepository.findAllByWuaId(user.webUserAccountId()).isEmpty();

    teamRoleRepository.deleteByWuaIdAndTeam(wuaId, team);

    var newTeamRoles = roles.stream()
        .map(role -> {
          var teamRole = new TeamRole();
          teamRole.setTeam(team);
          teamRole.setRole(role);
          teamRole.setWuaId(wuaId);
          return teamRole;
        }).toList();

    teamRoleRepository.saveAll(newTeamRoles);

    energyPortalAccountsMessagePublishingService.publishUsersRolesForTeam(
        wuaId,
        team.getId().toString(),
        team.getTeamType().name(),
        roles.stream().map(Role::name).collect(Collectors.toSet())
    );

    if (isNewUser) {
      energyPortalServiceAccessService.addUser(wuaId);
    }

    if (teamRoleRepository.findAllByWuaId(wuaId).isEmpty()) {
      energyPortalServiceAccessService.removeUser(wuaId);
    }
  }

  @Transactional
  public void removeUserFromTeam(Long wuaId, Team team) {
    if (!willManageTeamRoleBePresentAfterMemberRemoval(team, wuaId)) {
      throw new TeamManagementException("Can't remove last team manager user %s from team %s".formatted(wuaId, team.getId()));
    }

    handleUserRemovalFromTeam(wuaId, team);
  }

  @Transactional
  @EventListener(UserCancelledEvent.class)
  public void onUserCancelledEvent(UserCancelledEvent event) {
    var wuaId = event.wuaId();

    for (Team team : getTeamsUserIsMemberOf(wuaId)) {
      // there is intentionally no check here to block this removal. If a user is cancelled it's assumed that they cannot
      // sign in to the Energy Portal and manage this team, meaning that it's safe to remove them from this team
      handleUserRemovalFromTeam(wuaId, team);
      LOGGER.info("Removed user {} from team {}", wuaId, team.getId());
    }
  }

  public boolean willManageTeamRoleBePresentAfterMemberRoleUpdate(Team team, Long wuaId, List<Role> membersNewRoles) {
    if (membersNewRoles.contains(Role.TEAM_MANAGER)) {
      return true;
    }
    return willManageTeamRoleBePresentAfterMemberRemoval(team, wuaId);
  }

  public boolean willManageTeamRoleBePresentAfterMemberRemoval(Team team, Long wuaId) {
    return teamRoleRepository.findByTeam(team).stream()
        .filter(teamRole -> !teamRole.getWuaId().equals(wuaId))
        .anyMatch(teamRole -> teamRole.getRole().equals(Role.TEAM_MANAGER));
  }

  public boolean doesScopedTeamWithReferenceExist(TeamType teamType, TeamScopeReference scopeRef) {
    return teamRepository.findByTeamTypeAndScopeTypeAndScopeId(teamType, scopeRef.getType(), scopeRef.getId())
        .isPresent();
  }

  public boolean canManageTeam(Team team, long wuaId) {
    if (team.getTeamType().isScoped()) {
      return getScopedTeamsOfTypeUserCanManage(team.getTeamType(), wuaId)
          .stream()
          .anyMatch(scopedTeam -> scopedTeam.getId().equals(team.getId()));
    } else {
      return getStaticTeamOfTypeUserCanManage(team.getTeamType(), wuaId).isPresent();
    }
  }

  public boolean isMemberOfTeam(Team team, long wuaId) {
    return teamRoleRepository.existsByTeamAndWuaId(team, wuaId);
  }

  public boolean userCanManageAnyOrganisationTeam(long wuaId) {
    return teamQueryService.userHasStaticRole(wuaId, TeamType.REGULATOR, Role.THIRD_PARTY_TEAM_MANAGER);
  }

  public boolean userCanManageAnyConsulteeTeam(long wuaId) {
    return userCanManageAnyOrganisationTeam(wuaId);
  }

  private void handleUserRemovalFromTeam(Long wuaId, Team team) {
    teamRoleRepository.deleteByWuaIdAndTeam(wuaId, team);
    energyPortalAccountsMessagePublishingService.publishRemoveUserFromTeam(
        wuaId,
        team.getId().toString()
    );

    if (!teamRoleRepository.findAllByWuaId(wuaId).isEmpty()) {
      return;
    }

    energyPortalServiceAccessService.removeUser(wuaId);
  }

  private List<Team> getAllScopedTeamsOfType(TeamType teamType) {
    if (!teamType.isScoped()) {
      throw new TeamManagementException("TeamType %s is static, expected scoped".formatted(teamType));
    }
    return teamRepository.findByTeamType(teamType);
  }

  private List<Team> getTeamsUserCanManage(Long wuaId) {
    var userTeamRoles = teamRoleRepository.findByWuaIdAndRole(wuaId, Role.TEAM_MANAGER);
    return userTeamRoles.stream()
        .map(TeamRole::getTeam)
        .toList();
  }

  private Set<Team> getTeamsUserIsMemberOf(Long wuaId) {
    var userTeamRoles = teamRoleRepository.findAllByWuaId(wuaId);
    return userTeamRoles.stream()
        .map(TeamRole::getTeam)
        .collect(Collectors.toSet());
  }

  private List<Team> getTeamsOfTypeUserCanManage(TeamType teamType, Long wuaId) {
    return getTeamsUserCanManage(wuaId).stream()
        .filter(team -> team.getTeamType().equals(teamType))
        .toList();
  }

  private Set<Team> getTeamsOfTypeUserIsMemberOf(TeamType teamType, Long wuaId) {
    return getTeamsUserIsMemberOf(wuaId).stream()
        .filter(team -> team.getTeamType().equals(teamType))
        .collect(Collectors.toSet());
  }

}