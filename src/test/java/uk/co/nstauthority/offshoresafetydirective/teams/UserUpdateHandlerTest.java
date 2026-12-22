package uk.co.nstauthority.offshoresafetydirective.teams;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import uk.co.fivium.energyportal.accounts.epmq.messages.UserDto;

@ExtendWith(MockitoExtension.class)
class UserUpdateHandlerTest {

  @Mock
  private ApplicationEventPublisher applicationEventPublisher;

  @InjectMocks
  private UserUpdateHandler userUpdateHandler;

  @Test
  void accept_whenNotCancelled_thenDoNothing() {
    var userDto = createUserDto("ACTIVE");

    userUpdateHandler.accept(userDto);

    verifyNoInteractions(applicationEventPublisher);
  }

  @Test
  void accept_whenCancelled_thenPublishUserCancelledEvent() {
    var userDto = createUserDto("CANCELLED");

    userUpdateHandler.accept(userDto);

    verify(applicationEventPublisher).publishEvent(new UserCancelledEvent(userDto.wuaId()));
  }

  private UserDto createUserDto(String status) {
    return new UserDto(
        1L,
        1L,
        "Test",
        "User",
        "test.user@domain.com",
        "12345678910",
        "Test",
        status
    );
  }
}
