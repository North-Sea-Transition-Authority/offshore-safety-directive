package uk.co.nstauthority.offshoresafetydirective.teams;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import uk.co.fivium.energyportal.accounts.epmq.messages.UserDto;
import uk.co.fivium.energyportal.starter.accounts.EnergyPortalUserUpdatedConsumer;

@Component
class UserUpdateHandler implements EnergyPortalUserUpdatedConsumer {

  private final ApplicationEventPublisher applicationEventPublisher;

  UserUpdateHandler(ApplicationEventPublisher applicationEventPublisher) {
    this.applicationEventPublisher = applicationEventPublisher;
  }

  @Override
  public void accept(UserDto userDto) {
    if (userDto.isCancelled()) {
      applicationEventPublisher.publishEvent(new UserCancelledEvent(userDto.wuaId()));
    }
  }
}
