package cn.edu.nwpu.labassistant.infrastructure.mapper;

import cn.edu.nwpu.labassistant.auth.UserAccount;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UserMapper {

    @Select("""
            SELECT id, user_no, username, password_hash, role, training_status
            FROM `user`
            WHERE username = #{username}
            """)
    UserAccount findByUsername(String username);

    @Select("""
            SELECT id, user_no, username, password_hash, role, training_status
            FROM `user`
            WHERE id = #{id}
            """)
    UserAccount findById(long id);
}
